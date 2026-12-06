package io.finflow.notification.api;

import io.finflow.notification.application.NotificationTxService;
import io.finflow.notification.domain.NotificationValidationException;
import io.finflow.notification.domain.UserInbox;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class InboxController {

    private static final int MAX_PAGE_SIZE = 100;

    private final NotificationTxService txService;

    public InboxController(NotificationTxService txService) {
        this.txService = txService;
    }

    @GetMapping({"/api/v1/inbox", "/api/v1/notifications/inbox"})
    public ResponseEntity<InboxPageResponse> getInbox(
            @RequestHeader("X-User-Id") String userId,
            @RequestParam(name = "unreadOnly", defaultValue = "false") boolean unreadOnly,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size
    ) {
        if (userId == null || userId.isBlank()) {
            throw new NotificationValidationException("Header 'X-User-Id' must not be blank");
        }
        if (page < 0) {
            throw new NotificationValidationException("Query parameter 'page' must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new NotificationValidationException("Query parameter 'size' must be between 1 and " + MAX_PAGE_SIZE);
        }

        NotificationTxService.InboxQueryResult result = txService.getInbox(
                userId.trim(),
                unreadOnly,
                PageRequest.of(page, size)
        );
        return ResponseEntity.ok(InboxPageResponse.from(result));
    }

    @PostMapping({"/api/v1/inbox/{id}/read", "/api/v1/notifications/inbox/{id}/read"})
    public ResponseEntity<InboxItemResponse> markRead(
            @PathVariable("id") String id,
            @RequestHeader("X-User-Id") String userId
    ) {
        if (userId == null || userId.isBlank()) {
            throw new NotificationValidationException("Header 'X-User-Id' must not be blank");
        }
        UserInbox updated = txService.markInboxRead(id, userId.trim());
        return ResponseEntity.ok(InboxItemResponse.from(updated));
    }
}
