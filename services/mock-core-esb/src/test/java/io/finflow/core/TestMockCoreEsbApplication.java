package io.finflow.core;

import org.springframework.boot.SpringApplication;

/** Run the service locally against a throwaway Testcontainers PostgreSQL (no docker compose needed). */
public class TestMockCoreEsbApplication {

    public static void main(String[] args) {
        SpringApplication.from(MockCoreEsbApplication::main).with(TestcontainersConfiguration.class).run(args);
    }
}
