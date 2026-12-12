package com.engineerbiz;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.TimeZone;

@SpringBootApplication
public class EngineerBizApplication {
    public static void main(String[] args) {
        // Enforce UTC JVM default timezone consistently with AppConfig and database timestamps.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(EngineerBizApplication.class, args);
    }
}