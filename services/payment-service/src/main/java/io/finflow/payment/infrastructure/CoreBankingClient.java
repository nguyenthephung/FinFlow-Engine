package io.finflow.payment.infrastructure;

import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.CoreBusinessRejectedException;
import io.finflow.payment.domain.CoreTimeoutException;
import io.finflow.payment.domain.CoreTxnNotFoundException;
import io.finflow.payment.domain.CoreUnavailableException;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.retry.Retry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.ConnectException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;

/**
 * Outbound HTTP client to mock-core-esb.
 * Wrapped strictly as Bulkhead (outer) -> CircuitBreaker (inner) -> RestClient.
 * NEVER uses @Retry on POST /core/transfers (non-idempotent money write policy).
 */
@Component
public class CoreBankingClient {

    private final RestClient restClient;
    private final Bulkhead coreTransferBulkhead;
    private final CircuitBreaker coreTransferCircuitBreaker;
    private final Retry coreInquiryRetry;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public CoreBankingClient(
            RestClient coreBankingRestClient,
            Bulkhead coreTransferBulkhead,
            CircuitBreaker coreTransferCircuitBreaker,
            Retry coreInquiryRetry,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry
    ) {
        this.restClient = coreBankingRestClient;
        this.coreTransferBulkhead = coreTransferBulkhead;
        this.coreTransferCircuitBreaker = coreTransferCircuitBreaker;
        this.coreInquiryRetry = coreInquiryRetry;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    public CorePostResponse postTransfer(
            String transferId,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String currency,
            String description
    ) {
        CorePostRequest body = new CorePostRequest(fromAccount, toAccount, amount, currency, description);
        Supplier<CorePostResponse> decorated = Bulkhead.decorateSupplier(
                coreTransferBulkhead,
                CircuitBreaker.decorateSupplier(
                        coreTransferCircuitBreaker,
                        () -> invokeCoreTransfer(transferId, body)
                )
        );
        return decorated.get();
    }

    /**
     * Idempotent GET inquiry by externalRef (= transferId).
     * Decorated with Resilience4j Retry (exponential backoff + jitter) ONLY for read inquiries.
     */
    public CoreInquiryResponse inquireTransfer(String transferId) {
        Supplier<CoreInquiryResponse> decorated = Retry.decorateSupplier(
                coreInquiryRetry,
                () -> invokeCoreInquiry(transferId)
        );
        return decorated.get();
    }

    /**
     * Idempotent GET daily statements from mock-core-esb for EOD T+0 reconciliation.
     * Decorated with Resilience4j Retry (read-only).
     */
    public CoreStatementPage fetchStatements(LocalDate date, int page, int size) {
        Supplier<CoreStatementPage> decorated = Retry.decorateSupplier(
                coreInquiryRetry,
                () -> invokeCoreStatements(date, page, size)
        );
        return decorated.get();
    }

    private CoreStatementPage invokeCoreStatements(LocalDate date, int page, int size) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "UNAVAILABLE";
        try {
            RestClient.RequestHeadersSpec<?> spec = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/core/statements")
                            .queryParam("date", date.toString())
                            .queryParam("page", page)
                            .queryParam("size", size)
                            .build());

            String traceparent = MDC.get(TraceContextFilter.MDC_TRACEPARENT);
            if (traceparent != null && !traceparent.isBlank()) {
                spec.header(TraceContextFilter.TRACEPARENT_HEADER, traceparent);
            }

            CoreStatementPage response = spec.retrieve().body(CoreStatementPage.class);
            if (response == null) {
                outcome = "UNAVAILABLE";
                throw new CoreUnavailableException("Empty statements response received from Core Banking", null);
            }
            outcome = "SUCCESS";
            return response;
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            outcome = "UNAVAILABLE";
            throw new CoreUnavailableException("Core Banking statements returned HTTP " + status, ex);
        } catch (ResourceAccessException ex) {
            outcome = "UNAVAILABLE";
            throw new CoreUnavailableException("Unable to fetch daily statements from Core Banking", ex);
        } finally {
            sample.stop(Timer.builder("finflow.core.statements.duration")
                    .description("Latency of outbound GET /core/statements calls")
                    .tag("outcome", outcome)
                    .register(meterRegistry));
        }
    }

    private CoreInquiryResponse invokeCoreInquiry(String transferId) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "UNAVAILABLE";
        try {
            RestClient.RequestHeadersSpec<?> spec = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/core/transfers")
                            .queryParam("ref", transferId)
                            .build());

            String traceparent = MDC.get(TraceContextFilter.MDC_TRACEPARENT);
            if (traceparent != null && !traceparent.isBlank()) {
                spec.header(TraceContextFilter.TRACEPARENT_HEADER, traceparent);
            }

            CoreInquiryResponse response = spec.retrieve().body(CoreInquiryResponse.class);
            if (response == null || response.status() == null) {
                outcome = "TIMEOUT";
                throw new CoreTimeoutException("Empty inquiry response received from Core Banking", null);
            }
            outcome = response.status();
            return response;
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            if (status == 404) {
                outcome = "NOT_FOUND";
                throw new CoreTxnNotFoundException(transferId);
            }
            outcome = "UNAVAILABLE";
            throw new CoreUnavailableException("Core Banking inquiry returned HTTP " + status, ex);
        } catch (ResourceAccessException ex) {
            if (isConnectionRefusedBeforeSend(ex)) {
                outcome = "UNAVAILABLE";
                throw new CoreUnavailableException("Unable to connect to Core Banking for inquiry", ex);
            }
            outcome = "TIMEOUT";
            throw new CoreTimeoutException("Core Banking inquiry timed out or I/O failed", ex);
        } finally {
            sample.stop(Timer.builder("finflow.core.inquiry.duration")
                    .description("Latency of outbound GET /core/transfers?ref= calls")
                    .tag("outcome", outcome)
                    .register(meterRegistry));
        }
    }

    private CorePostResponse invokeCoreTransfer(String transferId, CorePostRequest body) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "UNAVAILABLE";
        try {
            RestClient.RequestBodySpec spec = restClient.post()
                    .uri("/core/transfers")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-External-Ref", transferId);

            String traceparent = MDC.get(TraceContextFilter.MDC_TRACEPARENT);
            if (traceparent != null && !traceparent.isBlank()) {
                spec.header(TraceContextFilter.TRACEPARENT_HEADER, traceparent);
            }

            CorePostResponse response = spec.body(body).retrieve().body(CorePostResponse.class);
            if (response == null || response.coreTxnId() == null) {
                outcome = "TIMEOUT";
                throw new CoreTimeoutException("Empty response received from Core Banking", null);
            }
            outcome = "SUCCESS";
            return response;
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            if (status >= 400 && status < 500) {
                outcome = "BUSINESS_ERROR";
                throw mapBusinessRejection(ex);
            }
            outcome = "UNAVAILABLE";
            throw new CoreUnavailableException("Core Banking returned HTTP " + status, ex);
        } catch (ResourceAccessException ex) {
            if (isConnectionRefusedBeforeSend(ex)) {
                outcome = "UNAVAILABLE";
                throw new CoreUnavailableException("Unable to connect to Core Banking", ex);
            }
            outcome = "TIMEOUT";
            throw new CoreTimeoutException("Core Banking request timed out or I/O failed after send", ex);
        } finally {
            sample.stop(Timer.builder("finflow.core.call.duration")
                    .description("Latency of outbound POST /core/transfers calls")
                    .tag("outcome", outcome)
                    .register(meterRegistry));
        }
    }

    private CoreBusinessRejectedException mapBusinessRejection(RestClientResponseException ex) {
        String coreCode = null;
        String detail = "Transfer rejected by Core Banking";
        try {
            String rawBody = ex.getResponseBodyAsString();
            if (rawBody != null && !rawBody.isBlank()) {
                JsonNode root = objectMapper.readTree(rawBody);
                if (root.hasNonNull("code")) {
                    coreCode = root.get("code").asString();
                }
                if (root.hasNonNull("detail")) {
                    detail = root.get("detail").asString();
                }
            }
        } catch (Exception ignored) {
            // Fall back to default fail code if response body is not ProblemDetail JSON
        }

        String paymentFailCode = switch (coreCode == null ? "" : coreCode) {
            case "CORE_INSUFFICIENT_FUNDS" -> "INSUFFICIENT_FUNDS";
            case "CORE_ACCOUNT_NOT_FOUND" -> "ACCOUNT_NOT_FOUND";
            case "CORE_ACCOUNT_INACTIVE" -> "ACCOUNT_INACTIVE";
            default -> "CORE_REJECTED";
        };
        return new CoreBusinessRejectedException(paymentFailCode, detail);
    }

    private boolean isConnectionRefusedBeforeSend(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof ConnectException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    public record CorePostRequest(
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String currency,
            String description
    ) {
    }

    public record CorePostResponse(
            String coreTxnId,
            String externalRef,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String currency,
            String status,
            Instant processedAt,
            boolean idempotentReplay
    ) {
    }

    public record CoreInquiryResponse(
            String coreTxnId,
            String externalRef,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String currency,
            String status,
            Instant processedAt
    ) {
    }

    public record CoreStatementPage(
            LocalDate statementDate,
            String currency,
            long totalCount,
            BigDecimal totalAmount,
            int page,
            int size,
            boolean hasNext,
            List<CoreStatementEntry> entries
    ) {
    }

    public record CoreStatementEntry(
            String externalRef,
            String coreTxnId,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String currency,
            String status,
            Instant createdAt
    ) {
    }
}
