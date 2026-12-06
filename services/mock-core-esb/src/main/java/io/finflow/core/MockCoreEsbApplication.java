package io.finflow.core;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Mock Core Banking / ESB: ACID double-entry ledger + Chaos Control API
 */
@SpringBootApplication
public class MockCoreEsbApplication {

    public static void main(String[] args) {
        SpringApplication.run(MockCoreEsbApplication.class, args);
    }
}
