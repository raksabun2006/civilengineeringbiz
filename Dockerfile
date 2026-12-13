
# ==============================================================================
# EngineerBiz Backend - Production Dockerfile
# Java 25 + Spring Boot + Gradle
# ==============================================================================

# Stage 1: Build
FROM eclipse-temurin:25-jdk AS builder

WORKDIR /build

COPY gradlew ./
COPY gradle ./gradle
COPY build.gradle settings.gradle ./

RUN chmod +x ./gradlew

COPY src ./src

# Build the executable Spring Boot JAR
RUN ./gradlew clean bootJar -x test --no-daemon

# Select the executable JAR, excluding the plain JAR
RUN JAR="$(find build/libs -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar' | head -n 1)" \
    && test -n "$JAR" \
    && cp "$JAR" /build/app.jar

# Stage 2: Runtime
FROM eclipse-temurin:25-jre

WORKDIR /app

# Create non-root user
RUN groupadd --system engineerbiz \
    && useradd --system \
       --gid engineerbiz \
       --home-dir /app \
       --shell /usr/sbin/nologin \
       engineerbiz

COPY --from=builder --chown=engineerbiz:engineerbiz \
    /build/app.jar /app/app.jar

ENV SERVER_PORT=8080 \
    SPRING_PROFILES_ACTIVE=prod \
    JAVA_OPTS="-XX:+UseG1GC -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8080

USER engineerbiz

# Run executable Spring Boot JAR directly
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
