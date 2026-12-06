package io.finflow.payment.infrastructure;

import com.sun.net.httpserver.HttpServer;
import io.finflow.payment.domain.CoreTxnNotFoundException;
import io.finflow.payment.domain.CoreUnavailableException;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CoreBankingClientInquiryRetryTest {

    private HttpServer server;
    private AtomicInteger requestCount;
    private volatile int failCountBeforeSuccess;
    private volatile int responseStatus;
    private CoreBankingClient client;

    @BeforeEach
    void setUp() throws IOException {
        requestCount = new AtomicInteger(0);
        failCountBeforeSuccess = 0;
        responseStatus = 200;

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/core/transfers", exchange -> {
            int attempt = requestCount.incrementAndGet();
            int statusToSend = attempt <= failCountBeforeSuccess ? 503 : responseStatus;
            byte[] body;
            if (statusToSend == 200) {
                body = """
                        {
                          "coreTxnId": "CORE-01JEX5K9R8M2N4P6Q8S0T2V4W6",
                          "externalRef": "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                          "fromAccount": "1000000001",
                          "toAccount": "1000000002",
                          "amount": 1000000.00,
                          "currency": "VND",
                          "status": "POSTED",
                          "processedAt": "2026-12-06T05:00:00Z"
                        }
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
            } else {
                body = "{\"code\":\"ERROR\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/problem+json");
            }
            exchange.sendResponseHeaders(statusToSend, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        Retry retry = Retry.of("coreInquiry", RetryConfig.custom()
                .maxAttempts(3)
                .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(Duration.ofMillis(10), 2.0, 0.5))
                .retryExceptions(CoreUnavailableException.class)
                .ignoreExceptions(CoreTxnNotFoundException.class)
                .build());

        client = new CoreBankingClient(
                RestClient.builder().baseUrl(baseUrl).build(),
                Bulkhead.ofDefaults("coreTransfer"),
                CircuitBreaker.ofDefaults("coreTransfer"),
                retry,
                new ObjectMapper(),
                new SimpleMeterRegistry()
        );
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void inquireTransfer_transient503Then200_retriesWithBackoffAndSucceeds() {
        failCountBeforeSuccess = 2;
        responseStatus = 200;

        CoreBankingClient.CoreInquiryResponse response = client.inquireTransfer("01JEX5K9Q1A2B3C4D5E6F7G8H9");

        assertThat(response.status()).isEqualTo("POSTED");
        assertThat(response.coreTxnId()).isEqualTo("CORE-01JEX5K9R8M2N4P6Q8S0T2V4W6");
        assertThat(requestCount.get()).isEqualTo(3);
    }

    @Test
    void inquireTransfer_404NotFound_doesNotRetry() {
        responseStatus = 404;

        assertThatThrownBy(() -> client.inquireTransfer("01JEX5K9Q1A2B3C4D5E6F7G8H9"))
                .isInstanceOf(CoreTxnNotFoundException.class);

        assertThat(requestCount.get()).isEqualTo(1);
    }

    @Test
    void inquireTransfer_persistent503_exhaustsMaxAttemptsAndThrowsUnavailable() {
        failCountBeforeSuccess = 5;

        assertThatThrownBy(() -> client.inquireTransfer("01JEX5K9Q1A2B3C4D5E6F7G8H9"))
                .isInstanceOf(CoreUnavailableException.class);

        assertThat(requestCount.get()).isEqualTo(3);
    }
}
