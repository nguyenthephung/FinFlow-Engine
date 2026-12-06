package io.finflow.payment.application;

import io.finflow.payment.config.OutboxProperties;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxRelayServiceTest {

    private OutboxRelayTxService txService;
    private OutboxEventRepository outboxEventRepository;
    private KafkaTemplate<String, String> kafkaTemplate;
    private SimpleMeterRegistry meterRegistry;
    private OutboxRelayService relayService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        txService = mock(OutboxRelayTxService.class);
        outboxEventRepository = mock(OutboxEventRepository.class);
        kafkaTemplate = mock(KafkaTemplate.class);
        meterRegistry = new SimpleMeterRegistry();
        OutboxProperties props = new OutboxProperties(true, 500L, 50, 30, 5000L);
        relayService = new OutboxRelayService(txService, outboxEventRepository, kafkaTemplate, props, meterRegistry);
    }

    @Test
    void relayOnce_emptyBatch_returnsZeroWithoutTouchingKafka() {
        when(txService.claimBatch(50, 30)).thenReturn(List.of());

        OutboxRelayRunSummary summary = relayService.relayOnce();

        assertThat(summary).isEqualTo(new OutboxRelayRunSummary(0, 0, 0));
        verify(kafkaTemplate, never()).send(any(ProducerRecord.class));
        verify(txService, never()).markOutcomes(any(), any());
    }

    @SuppressWarnings("unchecked")
    @Test
    void relayOnce_validEvent_publishesWithTraceHeadersAndMarksSent() {
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        OutboxEvent event = OutboxEvent.newEvent(
                "01JEX5K9T0Z9Y8X7W6V5U4T3S2",
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "transfer.events",
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "TRANSFER_COMPLETED",
                "{\"status\":\"SUCCESS\"}",
                traceId,
                Instant.parse("2026-12-06T06:00:00Z")
        );
        when(txService.claimBatch(50, 30)).thenReturn(List.of(event));
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        OutboxRelayRunSummary summary = relayService.relayOnce();

        assertThat(summary).isEqualTo(new OutboxRelayRunSummary(1, 1, 0));

        ArgumentCaptor<ProducerRecord<String, String>> recordCaptor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(recordCaptor.capture());
        ProducerRecord<String, String> sent = recordCaptor.getValue();

        assertThat(sent.topic()).isEqualTo("transfer.events");
        assertThat(sent.key()).isEqualTo("01JEX5K9Q1A2B3C4D5E6F7G8H9");
        assertThat(sent.value()).isEqualTo("{\"status\":\"SUCCESS\"}");
        assertThat(headerValue(sent, OutboxRelayService.HEADER_EVENT_ID)).isEqualTo("01JEX5K9T0Z9Y8X7W6V5U4T3S2");
        assertThat(headerValue(sent, OutboxRelayService.HEADER_EVENT_TYPE)).isEqualTo("TRANSFER_COMPLETED");
        assertThat(headerValue(sent, OutboxRelayService.HEADER_AGGREGATE_ID)).isEqualTo("01JEX5K9Q1A2B3C4D5E6F7G8H9");
        assertThat(headerValue(sent, OutboxRelayService.HEADER_X_TRACE_ID)).isEqualTo(traceId);
        assertThat(headerValue(sent, OutboxRelayService.HEADER_TRACEPARENT)).startsWith("00-" + traceId + "-");

        verify(txService).markOutcomes(eq(List.of("01JEX5K9T0Z9Y8X7W6V5U4T3S2")), eq(List.of()));
    }

    @SuppressWarnings("unchecked")
    @Test
    void relayOnce_kafkaFailure_recordsBackoffAndMasksDigitsInError() {
        OutboxEvent event = OutboxEvent.newEvent(
                "01JEX5K9T0Z9Y8X7W6V5U4T3S9",
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "audit.events",
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "TRANSFER_AUDIT_RECORD",
                "{}",
                null,
                Instant.parse("2026-12-06T06:00:00Z")
        );
        when(txService.claimBatch(50, 30)).thenReturn(List.of(event));
        CompletableFuture<SendResult<String, String>> failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new RuntimeException("Broker down for account 1000000001"));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(failedFuture);

        OutboxRelayRunSummary summary = relayService.relayOnce();

        assertThat(summary).isEqualTo(new OutboxRelayRunSummary(1, 0, 1));

        ArgumentCaptor<List<FailedOutboxEntry>> failedCaptor = ArgumentCaptor.forClass(List.class);
        verify(txService).markOutcomes(eq(List.of()), failedCaptor.capture());
        List<FailedOutboxEntry> failed = failedCaptor.getValue();
        assertThat(failed).hasSize(1);
        assertThat(failed.getFirst().id()).isEqualTo("01JEX5K9T0Z9Y8X7W6V5U4T3S9");
        assertThat(failed.getFirst().backoffSeconds()).isEqualTo(5);
        assertThat(failed.getFirst().errorMessage()).doesNotContain("1000000001").contains("****");
    }

    @Test
    void calculateBackoffSeconds_exponentialWithCapAt300() {
        assertThat(OutboxRelayService.calculateBackoffSeconds(0)).isEqualTo(5);
        assertThat(OutboxRelayService.calculateBackoffSeconds(1)).isEqualTo(10);
        assertThat(OutboxRelayService.calculateBackoffSeconds(2)).isEqualTo(20);
        assertThat(OutboxRelayService.calculateBackoffSeconds(6)).isEqualTo(300);
        assertThat(OutboxRelayService.calculateBackoffSeconds(20)).isEqualTo(300);
    }

    @Test
    @SuppressWarnings("unchecked")
    void relayOnce_unorderedClaimedBatch_publishesInCreatedAtThenIdOrder() {
        OutboxEvent later = OutboxEvent.newEvent(
                "01JEX5K9T0Z9Y8X7W6V5U4T3S2",
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "transfer.events",
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "TRANSFER_COMPLETED",
                "{}",
                null,
                Instant.parse("2026-12-06T06:00:02Z")
        );
        OutboxEvent earlier = OutboxEvent.newEvent(
                "01JEX5K9T0Z9Y8X7W6V5U4T3S1",
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "transfer.events",
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "TRANSFER_INITIATED",
                "{}",
                null,
                Instant.parse("2026-12-06T06:00:01Z")
        );
        // Simulate Postgres UPDATE ... RETURNING returning rows in reversed order
        when(txService.claimBatch(50, 30)).thenReturn(List.of(later, earlier));
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        relayService.relayOnce();

        ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate, org.mockito.Mockito.times(2)).send(captor.capture());
        List<ProducerRecord<String, String>> sent = captor.getAllValues();
        assertThat(headerValue(sent.get(0), OutboxRelayService.HEADER_EVENT_TYPE)).isEqualTo("TRANSFER_INITIATED");
        assertThat(headerValue(sent.get(1), OutboxRelayService.HEADER_EVENT_TYPE)).isEqualTo("TRANSFER_COMPLETED");
    }

    private String headerValue(ProducerRecord<String, String> record, String key) {
        var header = record.headers().lastHeader(key);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }
}
