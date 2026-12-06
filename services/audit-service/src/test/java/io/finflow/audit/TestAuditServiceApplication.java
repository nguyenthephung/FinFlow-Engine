package io.finflow.audit;

import org.springframework.boot.SpringApplication;

/** Run the service locally against a throwaway Testcontainers PostgreSQL (no docker compose needed). */
public class TestAuditServiceApplication {

    public static void main(String[] args) {
        SpringApplication.from(AuditServiceApplication::main).with(TestcontainersConfiguration.class).run(args);
    }
}
