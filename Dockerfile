
# ==============================================================================
# BizEngineer Backend - Production Dockerfile
# Java 25 + Spring Boot + Gradle
# ==============================================================================

# ------------------------------------------------------------------------------
# Stage 1: Build Application
# ------------------------------------------------------------------------------
FROM eclipse-temurin:25-jdk AS builder

WORKDIR /build

# Copy Gradle wrapper and configuration first for caching
COPY gradlew ./
COPY gradle ./gradle
COPY build.gradle settings.gradle ./

# Download dependencies and verify Gradle
RUN chmod +x ./gradlew && ./gradlew --version

# Copy application source
COPY src ./src

# Build Spring Boot executable JAR
RUN ./gradlew clean bootJar -x test --no-daemon

# Extract Spring Boot layers
WORKDIR /build/layers

RUN java -Djarmode=tools \
    -jar /build/build/libs/*.jar \
    extract --layers \
    --destination /build/layers


# ------------------------------------------------------------------------------
# Stage 2: Production Runtime
# ------------------------------------------------------------------------------
FROM eclipse-temurin:25-jre AS runtime

# Create non-root application user
RUN groupadd --system engineerbiz \
    && useradd --system \
       --gid engineerbiz \
       --home-dir /app \
       --shell /usr/sbin/nologin \
       engineerbiz

WORKDIR /app

# Copy Spring Boot layers
COPY --from=builder --chown=engineerbiz:engineerbiz \
    /build/layers/dependencies/ ./

COPY --from=builder --chown=engineerbiz:engineerbiz \
    /build/layers/spring-boot-loader/ ./

COPY --from=builder --chown=engineerbiz:engineerbiz \
    /build/layers/snapshot-dependencies/ ./

COPY --from=builder --chown=engineerbiz:engineerbiz \
    /build/layers/application/ ./

# Runtime configuration
ENV SERVER_PORT=8080 \
    SPRING_PROFILES_ACTIVE=prod \
    JAVA_OPTS="-XX:+UseG1GC -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8080

# Run as non-root
USER engineerbiz

# Start Spring Boot application
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
