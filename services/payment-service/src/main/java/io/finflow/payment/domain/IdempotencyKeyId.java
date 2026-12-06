package io.finflow.payment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class IdempotencyKeyId implements Serializable {

    @Column(name = "user_id", length = 64, nullable = false)
    private String userId;

    @Column(name = "idem_key", nullable = false)
    private UUID idemKey;

    protected IdempotencyKeyId() {
    }

    public IdempotencyKeyId(String userId, UUID idemKey) {
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.idemKey = Objects.requireNonNull(idemKey, "idemKey must not be null");
    }

    public String getUserId() {
        return userId;
    }

    public UUID getIdemKey() {
        return idemKey;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof IdempotencyKeyId that)) return false;
        return Objects.equals(userId, that.userId) && Objects.equals(idemKey, that.idemKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId, idemKey);
    }
}
