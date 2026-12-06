package io.finflow.notification.application;

import io.finflow.notification.config.KafkaTraceContext;
import io.finflow.notification.config.TraceContextFilter;
import io.finflow.notification.domain.NotificationChannel;
import io.finflow.notification.domain.TransferEventPayload;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.DltStrategy;
import org.springframework.kafka.retrytopic.TopicSuffixingStrategy;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Consumer Group 1: noti-ws-inbox
 * Persists user_inbox first, then pushes realtime STOMP message.
 * Uses isolated retry topics (transfer.events-ws-retry-*) and DLT (transfer.events-ws-dlt).
 */
@Component
public class WsInboxKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(WsInboxKafkaConsumer.class);
    public static final String GROUP_ID = "noti-ws-inbox";

    private final WsInboxNotificationService wsInboxNotificationService;
    private final NotificationTxService txService;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public WsInboxKafkaConsumer(
            WsInboxNotificationService wsInboxNotificationService,
            NotificationTxService txService,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry
    ) {
        this.wsInboxNotificationService = wsInboxNotificationService;
        this.txService = txService;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    @RetryableTopic(
            attempts = "${finflow.notification.retry.attempts:4}",
            backOff = @BackOff(
                    delayString = "${finflow.notification.retry.delay-ms:1000}",
                    multiplierString = "${finflow.notification.retry.multiplier:2.0}",
                    maxDelayString = "${finflow.notification.retry.max-delay-ms:10000}"
            ),
            retryTopicSuffix = "-ws-retry",
            dltTopicSuffix = "-ws-dlt",
            topicSuffixingStrategy = TopicSuffixingStrategy.SUFFIX_WITH_INDEX_VALUE,
            dltStrategy = DltStrategy.FAIL_ON_ERROR,
            autoCreateTopics = "${finflow.notification.retry.auto-create-topics:true}"
    )
    @KafkaListener(
            id = GROUP_ID,
            groupId = GROUP_ID,
            topics = "${finflow.notification.topic:transfer.events}"
    )
    public void onTransferEvent(ConsumerRecord<String, String> record) {
        try (KafkaTraceContext.Scope ignored = KafkaTraceContext.bind(record)) {
            TransferEventPayload payload = parsePayload(record);
            String traceId = MDC.get(TraceContextFilter.MDC_TRACE_ID);
            wsInboxNotificationService.processEvent(payload, traceId);
        }
    }

    @DltHandler
    public void onDlt(ConsumerRecord<String, String> record) {
        try (KafkaTraceContext.Scope ignored = KafkaTraceContext.bind(record)) {
            String eventId = resolveEventId(record);
            String traceId = MDC.get(TraceContextFilter.MDC_TRACE_ID);
            log.error(
                    "Message routed to DLT group={} topic={} partition={} offset={} eventId={} traceId={}",
                    GROUP_ID,
                    record.topic(),
                    record.partition(),
                    record.offset(),
                    eventId,
                    traceId
            );
            Counter.builder("finflow.notification.dlt.total")
                    .description("Total notification messages routed to Dead Letter Topic")
                    .tag("group", GROUP_ID)
                    .register(meterRegistry)
                    .increment();

            if (eventId != null && !eventId.isBlank()) {
                txService.markDlt(eventId, NotificationChannel.INBOX_WS, "Exhausted retries and routed to " + record.topic());
            }
        }
    }

    private TransferEventPayload parsePayload(ConsumerRecord<String, String> record) {
        TransferEventPayload parsed = objectMapper.readValue(record.value(), TransferEventPayload.class);
        if (parsed.eventId() == null || parsed.eventId().isBlank()) {
            String headerEventId = KafkaTraceContext.headerAsString(record, "eventId");
            if (headerEventId != null && !headerEventId.isBlank()) {
                return new TransferEventPayload(
                        headerEventId,
                        parsed.eventType(),
                        parsed.occurredAt(),
                        parsed.traceId(),
                        parsed.transferId(),
                        parsed.userId(),
                        parsed.fromAccountMasked(),
                        parsed.toAccountMasked(),
                        parsed.amount(),
                        parsed.fee(),
                        parsed.currency(),
                        parsed.status(),
                        parsed.coreTxnId(),
                        parsed.failCode()
                );
            }
        }
        return parsed;
    }

    private String resolveEventId(ConsumerRecord<String, String> record) {
        String headerEventId = KafkaTraceContext.headerAsString(record, "eventId");
        if (headerEventId != null && !headerEventId.isBlank()) {
            return headerEventId;
        }
        try {
            return objectMapper.readValue(record.value(), TransferEventPayload.class).eventId();
        } catch (Exception ex) {
            return null;
        }
    }
}
