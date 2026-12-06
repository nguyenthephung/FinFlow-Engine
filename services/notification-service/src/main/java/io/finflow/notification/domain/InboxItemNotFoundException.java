package io.finflow.notification.domain;

public class InboxItemNotFoundException extends RuntimeException {

    private final String code = "INBOX_ITEM_NOT_FOUND";

    public InboxItemNotFoundException(String inboxId) {
        super("Inbox notification not found: " + inboxId);
    }

    public String getCode() {
        return code;
    }
}
