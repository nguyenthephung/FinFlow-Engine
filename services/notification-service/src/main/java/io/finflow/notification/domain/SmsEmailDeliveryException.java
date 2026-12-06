package io.finflow.notification.domain;

public class SmsEmailDeliveryException extends RuntimeException {

    public SmsEmailDeliveryException(String message) {
        super(message);
    }

    public SmsEmailDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
