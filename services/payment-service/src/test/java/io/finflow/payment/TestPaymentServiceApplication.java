package io.finflow.payment;

import org.springframework.boot.SpringApplication;

/** Run the service locally against a throwaway Testcontainers PostgreSQL (no docker compose needed). */
public class TestPaymentServiceApplication {

    public static void main(String[] args) {
        SpringApplication.from(PaymentServiceApplication::main).with(TestcontainersConfiguration.class).run(args);
    }
}
