package io.finflow.payment.application;

import io.finflow.payment.config.OutboxProperties;
import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.OutboxStatus;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Orchestrates Transactional Outbox Relay using Claim-and-Release (NEVER @Transactional):
 * 1. TX-Claim: FOR UPDATE SKIP LOCKED + locked_until lease (commits immediately, releases DB conn).
 * 2. Kafka Publish: KafkaTemplate.send(ProducerRecord) OUTSIDE any DB transaction, propagating trace headers.
 * 3. TX-MarkSent: Marks succeeded events SENT and failed events with incremented retry_count + backoff.
 */
@Service
public class OutboxRelayService {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayService.class);
    private static final int BASE_BACKOFF_SECONDS = 5;
    private static final int MAX_BACKOFF_SECONDS = 300;
    private static final Pattern LONG_DIGIT_RUN = Pattern.compile("\\b\\d{8,}\\b");

    public static final String HEADER_EVENT_ID = "eventId";
    public static final String HEADER_EVENT_TYPE = "eventType";
    public static final String HEADER_AGGREGATE_ID = "aggregateId";
    public static final String HEADER_X_TRACE_ID = "X-Trace-Id";
    public static final String HEADER_TRACEPARENT = TraceContextFilter.TRACEPARENT_HEADER;

    private final OutboxRelayTxService outboxRelayTxService;
    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxProperties properties;
    private final MeterRegistry meterRegistry;

    public OutboxRelayService(
            OutboxRelayTxService outboxRelayTxService,
            OutboxEventRepository outboxEventRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            OutboxProperties properties,
            MeterRegistry meterRegistry
    ) {
        this.outboxRelayTxService = outboxRelayTxService;
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
        this.meterRegistry = meterRegistry;

        Gauge.builder("finflow.outbox.pending.count", this, OutboxRelayService::safePendingCount)
                .description("Number of outbox_event records currently in NEW status")
                .register(meterRegistry);
    }

    public OutboxRelayRunSummary relayOnce() {
        List<OutboxEvent> claimed = outboxRelayTxService.claimBatch(
                properties.batchSize(),
                properties.leaseSeconds()
        );
        if (claimed.isEmpty()) {
            return new OutboxRelayRunSummary(0, 0, 0);
        }

        // PostgreSQL UPDATE ... FROM due RETURNING o.* does not guarantee CTE ORDER BY preservation.
        // Sort in-memory by (createdAt ASC, id ASC) to preserve strict per-key ordering on Kafka partitions.
        List<OutboxEvent> orderedClaimed = new ArrayList<>(claimed);
        orderedClaimed.sort(Comparator
                .comparing(OutboxEvent::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(OutboxEvent::getId, Comparator.nullsLast(Comparator.naturalOrder())));

        List<String> succeededIds = new ArrayList<>(orderedClaimed.size());
        List<FailedOutboxEntry> failedEntries = new ArrayList<>();

        for (OutboxEvent event : orderedClaimed) {
            String previousTraceId = MDC.get(TraceContextFilter.MDC_TRACE_ID);
            if (event.getTraceId() != null && !event.getTraceId().isBlank()) {
                MDC.put(TraceContextFilter.MDC_TRACE_ID, event.getTraceId());
            }
            try {
                ProducerRecord<String, String> record = buildProducerRecord(event);
                kafkaTemplate.send(record).get(properties.sendTimeoutMs(), TimeUnit.MILLISECONDS);
                succeededIds.add(event.getId());
                recordSentMetric(event.getTopic());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                int backoffSeconds = calculateBackoffSeconds(event.getRetryCount());
                failedEntries.add(new FailedOutboxEntry(
                        event.getId(),
                        backoffSeconds,
                        sanitizeError(ex)
                ));
                recordFailedMetric(event.getTopic());
                log.warn(
                        "Outbox relay interrupted eventId={} topic={} retryCount={} backoffSeconds={}",
                        event.getId(),
                        event.getTopic(),
                        event.getRetryCount() + 1,
                        backoffSeconds
                );
                break;
            } catch (Exception ex) {
                int backoffSeconds = calculateBackoffSeconds(event.getRetryCount());
                failedEntries.add(new FailedOutboxEntry(
                        event.getId(),
                        backoffSeconds,
                        sanitizeError(ex)
                ));
                recordFailedMetric(event.getTopic());
                log.warn(
                        "Outbox relay failed eventId={} topic={} retryCount={} backoffSeconds={} reason={}",
                        event.getId(),
                        event.getTopic(),
                        event.getRetryCount() + 1,
                        backoffSeconds,
                        sanitizeError(ex)
                );
            } finally {
                if (previousTraceId != null) {
                    MDC.put(TraceContextFilter.MDC_TRACE_ID, previousTraceId);
                } else {
                    MDC.remove(TraceContextFilter.MDC_TRACE_ID);
                }
            }
        }

        outboxRelayTxService.markOutcomes(succeededIds, failedEntries);

        log.debug(
                "Outbox relay cycle completed claimed={} sent={} failed={}",
                claimed.size(),
                succeededIds.size(),
                failedEntries.size()
        );
        return new OutboxRelayRunSummary(claimed.size(), succeededIds.size(), failedEntries.size());
    }

    ProducerRecord<String, String> buildProducerRecord(OutboxEvent event) {
        ProducerRecord<String, String> record = new ProducerRecord<>(
                event.getTopic(),
                event.getEventKey(),
                event.getPayload()
        );
        addHeader(record, HEADER_EVENT_ID, event.getId());
        addHeader(record, HEADER_EVENT_TYPE, event.getEventType());
        addHeader(record, HEADER_AGGREGATE_ID, event.getAggregateId());

        String traceId = event.getTraceId();
        if (traceId != null && !traceId.isBlank()) {
            addHeader(record, HEADER_X_TRACE_ID, traceId);
            addHeader(record, HEADER_TRACEPARENT, TraceContextFilter.buildTraceparent(traceId));
        }
        return record;
    }

    static int calculateBackoffSeconds(int currentRetryCount) {
        int clampedRetry = Math.max(0, Math.min(currentRetryCount, 10));
        int delay = BASE_BACKOFF_SECONDS * (1 << clampedRetry);
        return Math.min(delay, MAX_BACKOFF_SECONDS);
    }

    private void addHeader(ProducerRecord<String, String> record, String key, String value) {
        if (value != null) {
            record.headers().add(new RecordHeader(key, value.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private void recordSentMetric(String topic) {
        Counter.builder("finflow.outbox.relay.sent.total")
                .description("Total outbox events successfully published to Kafka")
                .tag("topic", topic)
                .register(meterRegistry)
                .increment();
    }

    private void recordFailedMetric(String topic) {
        Counter.builder("finflow.outbox.relay.failed.total")
                .description("Total outbox event Kafka publish failures")
                .tag("topic", topic)
                .register(meterRegistry)
                .increment();
    }

    private double safePendingCount() {
        try {
            return outboxEventRepository.countByStatus(OutboxStatus.NEW);
        } catch (Exception ex) {
            return 0.0;
        }
    }

    private String sanitizeError(Throwable ex) {
        Throwable root = ex.getCause() != null ? ex.getCause() : ex;
        String msg = root.getMessage();
        String raw = root.getClass().getSimpleName() + (msg != null && !msg.isBlank() ? ": " + msg : "");
        return LONG_DIGIT_RUN.matcher(raw).replaceAll("****");
    }
}
