package io.finflow.notification;

import org.springframework.boot.SpringApplication;

/** Run the service locally against a throwaway Testcontainers PostgreSQL (no docker compose needed). */
public class TestNotificationServiceApplication {

    public static void main(String[] args) {
        SpringApplication.from(NotificationServiceApplication::main).with(TestcontainersConfiguration.class).run(args);
    }
}
