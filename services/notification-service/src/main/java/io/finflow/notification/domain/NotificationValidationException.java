package io.finflow.notification.domain;

public class NotificationValidationException extends RuntimeException {

    private final String code = "VALIDATION_ERROR";

    public NotificationValidationException(String message) {
        super(message);
    }

    public String getCode() {
        return code;
    }
}
