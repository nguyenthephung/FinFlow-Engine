package io.finflow.notification.api;

import io.finflow.notification.application.NotificationTxService;

import java.util.List;

public record InboxPageResponse(
        List<InboxItemResponse> items,
        long unreadCount,
        int page,
        int size,
        long totalElements
) {
    public static InboxPageResponse from(NotificationTxService.InboxQueryResult result) {
        return new InboxPageResponse(
                result.page().getContent().stream().map(InboxItemResponse::from).toList(),
                result.unreadCount(),
                result.page().getNumber(),
                result.page().getSize(),
                result.page().getTotalElements()
        );
    }
}
