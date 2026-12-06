package io.finflow.payment.e2e;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Shared Testcontainers E2E environment for Phase 1 Acceptance Tests:
 * - PostgreSQL 16 (payment_db)
 * - PostgreSQL 16 (core_db)
 * - Redis 7 (Redisson distributed lock)
 * - Real mock-core-esb process running against core_db
 */
public final class Phase1E2EEnvironment {

    private static final Object LOCK = new Object();
    private static volatile Phase1E2EEnvironment instance;

    private final PostgreSQLContainer paymentPostgres;
    private final PostgreSQLContainer corePostgres;
    private final GenericContainer<?> redisContainer;
    private final Process coreProcess;
    private final int corePort;
    private final String coreBaseUrl;
    private final JdbcTemplate coreJdbc;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    private Phase1E2EEnvironment() {
        this.objectMapper = new ObjectMapper();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();

        this.paymentPostgres = new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
                .withDatabaseName("payment_db")
                .withUsername("payment_svc")
                .withPassword("payment_pw");
        this.corePostgres = new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
                .withDatabaseName("core_db")
                .withUsername("core_svc")
                .withPassword("core_pw");
        this.redisContainer = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                .withExposedPorts(6379);

        this.paymentPostgres.start();
        this.corePostgres.start();
        this.redisContainer.start();

        this.corePort = findFreePort();
        this.coreBaseUrl = "http://127.0.0.1:" + corePort;
        this.coreProcess = startMockCoreEsb();
        waitForCoreHealthy();

        DriverManagerDataSource coreDs = new DriverManagerDataSource(
                corePostgres.getJdbcUrl(),
                corePostgres.getUsername(),
                corePostgres.getPassword()
        );
        this.coreJdbc = new JdbcTemplate(coreDs);

        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "phase1-e2e-shutdown"));
    }

    public static Phase1E2EEnvironment getInstance() {
        if (instance == null) {
            synchronized (LOCK) {
                if (instance == null) {
                    instance = new Phase1E2EEnvironment();
                }
            }
        }
        return instance;
    }

    public void registerPaymentProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", paymentPostgres::getJdbcUrl);
        registry.add("spring.datasource.username", paymentPostgres::getUsername);
        registry.add("spring.datasource.password", paymentPostgres::getPassword);
        registry.add("finflow.redis.enabled", () -> "true");
        registry.add("finflow.redis.address",
                () -> "redis://" + redisContainer.getHost() + ":" + redisContainer.getMappedPort(6379));
        registry.add("finflow.core.base-url", () -> coreBaseUrl);
        registry.add("finflow.core.connect-timeout-ms", () -> "1000");
        registry.add("finflow.core.read-timeout-ms", () -> "3000");
    }

    public String coreBaseUrl() {
        return coreBaseUrl;
    }

    public JdbcTemplate coreJdbc() {
        return coreJdbc;
    }

    public void setChaosConfig(String mode, int delayMs) throws IOException, InterruptedException {
        String body = """
                {"mode": "%s", "delayMs": %d}
                """.formatted(mode, delayMs);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(coreBaseUrl + "/chaos/config"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("Failed to set chaos config: HTTP " + resp.statusCode() + " " + resp.body());
        }
    }

    public HttpResponse<String> getCoreTransferByRef(String externalRef) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(coreBaseUrl + "/core/transfers?ref=" + externalRef))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }

    public HttpResponse<String> postCoreTransferDirect(
            String externalRef,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String description
    ) throws IOException, InterruptedException {
        String body = """
                {
                  "fromAccount": "%s",
                  "toAccount": "%s",
                  "amount": %s,
                  "currency": "VND",
                  "description": "%s"
                }
                """.formatted(fromAccount, toAccount, amount.toPlainString(), description);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(coreBaseUrl + "/core/transfers"))
                .header("Content-Type", "application/json")
                .header("X-External-Ref", externalRef)
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }

    public long getCorePostTransfersRequestCount() throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(coreBaseUrl + "/actuator/metrics/http.server.requests?tag=uri:/core/transfers&tag=method:POST"))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() == 404) {
            return 0L;
        }
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("Failed to query core metrics: HTTP " + resp.statusCode());
        }
        JsonNode root = objectMapper.readTree(resp.body());
        for (JsonNode measurement : root.path("measurements")) {
            if ("COUNT".equals(measurement.path("statistic").asString())) {
                return Math.round(measurement.path("value").asDouble());
            }
        }
        return 0L;
    }

    public void resetCoreAccountsToSeed() {
        coreJdbc.update("UPDATE core_account SET balance = 500000000.00, status = 'ACTIVE', updated_at = now() WHERE account_no = '1000000001'");
        coreJdbc.update("UPDATE core_account SET balance = 500000000.00, status = 'ACTIVE', updated_at = now() WHERE account_no = '1000000002'");
        coreJdbc.update("UPDATE core_account SET balance = 200000000.00, status = 'ACTIVE', updated_at = now() WHERE account_no = '1000000003'");
        coreJdbc.update("UPDATE core_account SET balance = 100000000.00, status = 'ACTIVE', updated_at = now() WHERE account_no = '1000000004'");
        coreJdbc.update("UPDATE core_account SET balance = 50000000.00,  status = 'ACTIVE', updated_at = now() WHERE account_no = '1000000005'");
        coreJdbc.update("UPDATE core_account SET balance = 10000000.00,  status = 'FROZEN', updated_at = now() WHERE account_no = '1000000099'");
    }

    public void setCoreBalance(String accountNo, BigDecimal balance) {
        coreJdbc.update("UPDATE core_account SET balance = ?, updated_at = now() WHERE account_no = ?", balance, accountNo);
    }

    public BigDecimal getCoreBalance(String accountNo) {
        return coreJdbc.queryForObject(
                "SELECT balance FROM core_account WHERE account_no = ?",
                BigDecimal.class,
                accountNo
        );
    }

    public BigDecimal getTotalCoreBalance() {
        return coreJdbc.queryForObject("SELECT SUM(balance) FROM core_account", BigDecimal.class);
    }

    public int countCoreLedgerByExternalRef(String externalRef) {
        Integer count = coreJdbc.queryForObject(
                "SELECT COUNT(*) FROM core_ledger_entry WHERE external_ref = ?",
                Integer.class,
                externalRef
        );
        return count == null ? 0 : count;
    }

    public int countDuplicateCoreLedgerEntries() {
        Integer count = coreJdbc.queryForObject(
                """
                SELECT COUNT(*) FROM (
                    SELECT external_ref FROM core_ledger_entry GROUP BY external_ref HAVING COUNT(*) > 1
                ) dup
                """,
                Integer.class
        );
        return count == null ? 0 : count;
    }

    private Process startMockCoreEsb() {
        Path jarPath = resolveMockCoreJar();
        String javaBin = ProcessHandle.current().info().command()
                .orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString());

        List<String> cmd = List.of(
                javaBin,
                "-Xmx256m",
                "-jar", jarPath.toAbsolutePath().toString(),
                "--server.port=" + corePort,
                "--spring.datasource.url=" + corePostgres.getJdbcUrl(),
                "--spring.datasource.username=" + corePostgres.getUsername(),
                "--spring.datasource.password=" + corePostgres.getPassword(),
                "--spring.datasource.hikari.maximum-pool-size=30"
        );
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            return pb.start();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start mock-core-esb jar: " + jarPath, ex);
        }
    }

    private Path resolveMockCoreJar() {
        List<Path> candidates = List.of(
                Path.of("../mock-core-esb/target/mock-core-esb-0.1.0-SNAPSHOT.jar"),
                Path.of("services/mock-core-esb/target/mock-core-esb-0.1.0-SNAPSHOT.jar")
        );
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException(
                "mock-core-esb jar not found. Build mock-core-esb first (e.g., `make build`). Checked: " + candidates
        );
    }

    private void waitForCoreHealthy() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        URI healthUri = URI.create(coreBaseUrl + "/actuator/health");
        while (System.nanoTime() < deadline) {
            if (!coreProcess.isAlive()) {
                throw new IllegalStateException("mock-core-esb exited prematurely with code " + coreProcess.exitValue());
            }
            try {
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(healthUri)
                        .timeout(Duration.ofSeconds(2))
                        .GET()
                        .build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200 && resp.body().contains("UP")) {
                    return;
                }
            } catch (Exception ignored) {
                // Retry until ready
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for mock-core-esb startup", ex);
            }
        }
        throw new IllegalStateException("Timed out waiting for mock-core-esb to become healthy at " + healthUri);
    }

    private static int findFreePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to allocate free TCP port", ex);
        }
    }

    private void shutdown() {
        if (coreProcess != null && coreProcess.isAlive()) {
            coreProcess.destroy();
            try {
                if (!coreProcess.waitFor(5, TimeUnit.SECONDS)) {
                    coreProcess.destroyForcibly();
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                coreProcess.destroyForcibly();
            }
        }
        redisContainer.stop();
        corePostgres.stop();
        paymentPostgres.stop();
    }
}
