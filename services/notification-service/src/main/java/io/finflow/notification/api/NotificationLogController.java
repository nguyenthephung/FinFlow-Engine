package io.finflow.notification.api;

import io.finflow.notification.application.NotificationTxService;
import io.finflow.notification.domain.NotificationValidationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationLogController {

    private final NotificationTxService txService;

    public NotificationLogController(NotificationTxService txService) {
        this.txService = txService;
    }

    @GetMapping("/logs")
    public ResponseEntity<List<NotificationLogResponse>> getLogs(
            @RequestParam("eventId") String eventId
    ) {
        if (eventId == null || eventId.isBlank()) {
            throw new NotificationValidationException("Query parameter 'eventId' must not be blank");
        }
        List<NotificationLogResponse> logs = txService.getLogsByEventId(eventId.trim()).stream()
                .map(NotificationLogResponse::from)
                .toList();
        return ResponseEntity.ok(logs);
    }
}
