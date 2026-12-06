package io.finflow.notification.application;

import io.finflow.notification.domain.NotificationChannel;
import io.finflow.notification.domain.TransferEventPayload;
import io.finflow.notification.domain.UserInbox;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WsInboxNotificationServiceTest {

    private NotificationTxService txService;
    private SimpMessagingTemplate messagingTemplate;
    private WsInboxNotificationService service;

    @BeforeEach
    void setUp() {
        txService = mock(NotificationTxService.class);
        messagingTemplate = mock(SimpMessagingTemplate.class);
        service = new WsInboxNotificationService(txService, messagingTemplate, new SimpleMeterRegistry());
    }

    @Test
    void processEvent_newEvent_persistsInboxBeforePushingWebSocketAndMarksSent() {
        TransferEventPayload event = sampleEvent("01JEX5K9T0Z9Y8X7W6V5U4T3S2");
        UserInbox inbox = UserInbox.create(
                "01JEX7A1B2C3D4E5F6G7H8J9K0",
                "user-001",
                event.eventId(),
                event.transferId(),
                event.eventType(),
                "Chuyển tiền thành công",
                "body",
                event.traceId(),
                event.occurredAt()
        );
        when(txService.claimInboxAndPersist(eq(event), anyString(), anyString(), eq(event.traceId())))
                .thenReturn(Optional.of(inbox));

        service.processEvent(event, event.traceId());

        InOrder order = inOrder(txService, messagingTemplate);
        order.verify(txService).claimInboxAndPersist(eq(event), anyString(), anyString(), eq(event.traceId()));
        order.verify(messagingTemplate).convertAndSend(eq("/topic/users/user-001/notifications"), any(InboxNotificationPush.class));
        order.verify(txService).markSent(event.eventId(), NotificationChannel.INBOX_WS);
    }

    @Test
    void processEvent_duplicateEvent_skipsWebSocketPush() {
        TransferEventPayload event = sampleEvent("01JEX5K9T0Z9Y8X7W6V5U4T3S2");
        when(txService.claimInboxAndPersist(eq(event), anyString(), anyString(), eq(event.traceId())))
                .thenReturn(Optional.empty());

        service.processEvent(event, event.traceId());

        verify(messagingTemplate, never()).convertAndSend(anyString(), any(Object.class));
        verify(txService, never()).markSent(anyString(), any());
    }

    @Test
    void processEvent_stompFailure_marksFailedAndRethrows() {
        TransferEventPayload event = sampleEvent("01JEX5K9T0Z9Y8X7W6V5U4T3S2");
        UserInbox inbox = UserInbox.create(
                "01JEX7A1B2C3D4E5F6G7H8J9K0",
                "user-001",
                event.eventId(),
                event.transferId(),
                event.eventType(),
                "title",
                "body",
                event.traceId(),
                event.occurredAt()
        );
        when(txService.claimInboxAndPersist(eq(event), anyString(), anyString(), eq(event.traceId())))
                .thenReturn(Optional.of(inbox));
        doThrow(new RuntimeException("Broker unavailable"))
                .when(messagingTemplate).convertAndSend(anyString(), any(Object.class));

        assertThatThrownBy(() -> service.processEvent(event, event.traceId()))
                .isInstanceOf(RuntimeException.class);

        verify(txService).markFailed(event.eventId(), NotificationChannel.INBOX_WS, "Broker unavailable");
    }

    private TransferEventPayload sampleEvent(String eventId) {
        return new TransferEventPayload(
                eventId,
                "TRANSFER_COMPLETED",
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
