package io.finflow.notification.application;

import io.finflow.notification.domain.NotificationChannel;
import io.finflow.notification.domain.SmsEmailDeliveryException;
import io.finflow.notification.domain.TransferEventPayload;
import io.finflow.notification.infrastructure.MockSmsEmailGateway;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SmsEmailNotificationServiceTest {

    private NotificationTxService txService;
    private MockSmsEmailGateway gateway;
    private SmsEmailNotificationService service;

    @BeforeEach
    void setUp() {
        txService = mock(NotificationTxService.class);
        gateway = mock(MockSmsEmailGateway.class);
        service = new SmsEmailNotificationService(txService, gateway, new SimpleMeterRegistry());
    }

    @Test
    void processEvent_transferInitiated_skippedWithoutSendingSmsOrEmail() {
        TransferEventPayload event = sampleEvent("TRANSFER_INITIATED");

        service.processEvent(event, null);

        verify(txService, never()).claimChannel(anyString(), any());
        verify(gateway, never()).send(any(), any(), anyString(), anyString(), any());
    }

    @Test
    void processEvent_transferCompleted_dispatchesSmsAndEmailIdempotently() {
        TransferEventPayload event = sampleEvent("TRANSFER_COMPLETED");
        when(txService.claimChannel(event.eventId(), NotificationChannel.SMS)).thenReturn(true);
        when(txService.claimChannel(event.eventId(), NotificationChannel.EMAIL)).thenReturn(true);

        service.processEvent(event, null);

        verify(gateway).send(eq(NotificationChannel.SMS), eq(event), anyString(), anyString(), isNull());
        verify(gateway).send(eq(NotificationChannel.EMAIL), eq(event), anyString(), anyString(), isNull());
        verify(txService).markSent(event.eventId(), NotificationChannel.SMS);
        verify(txService).markSent(event.eventId(), NotificationChannel.EMAIL);
    }

    @Test
    void processEvent_smsFailure_marksFailedAndRethrowsForRetryableTopic() {
        TransferEventPayload event = sampleEvent("TRANSFER_COMPLETED");
        when(txService.claimChannel(event.eventId(), NotificationChannel.SMS)).thenReturn(true);
        when(txService.claimChannel(event.eventId(), NotificationChannel.EMAIL)).thenReturn(true);
        doThrow(new SmsEmailDeliveryException("SMS gateway down"))
                .when(gateway).send(eq(NotificationChannel.SMS), eq(event), anyString(), anyString(), isNull());

        assertThatThrownBy(() -> service.processEvent(event, null))
                .isInstanceOf(SmsEmailDeliveryException.class);

        verify(txService).markFailed(event.eventId(), NotificationChannel.SMS, "SMS gateway down");
        verify(txService).markSent(event.eventId(), NotificationChannel.EMAIL);
    }

    private TransferEventPayload sampleEvent(String eventType) {
        return new TransferEventPayload(
                "01JEX5K9T0Z9Y8X7W6V5U4T3S2",
                eventType,
                Instant.parse("2026-12-06T06:00:00Z"),
                "4bf92f3577b34da6a3ce929d0e0e4736",
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "user-001",
                "****0001",
                "****0002",
                new BigDecimal("1500000.00"),
                BigDecimal.ZERO,
                "VND",
                "SUCCESS",
                "CORE-1",
                null
        );
    }
}
