package io.finflow.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class NotificationLogId implements Serializable {

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "event_id", length = 26, nullable = false, updatable = false)
    private String eventId;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", length = 16, nullable = false, updatable = false)
    private NotificationChannel channel;

    protected NotificationLogId() {
    }

    public NotificationLogId(String eventId, NotificationChannel channel) {
        this.eventId = eventId;
        this.channel = channel;
    }

    public String getEventId() {
        return eventId;
    }

    public NotificationChannel getChannel() {
        return channel;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof NotificationLogId that)) {
            return false;
        }
        return Objects.equals(eventId, that.eventId) && channel == that.channel;
    }

    @Override
    public int hashCode() {
        return Objects.hash(eventId, channel);
    }
}
