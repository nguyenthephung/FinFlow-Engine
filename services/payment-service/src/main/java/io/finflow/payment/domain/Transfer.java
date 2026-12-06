package io.finflow.payment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "transfer")
public class Transfer {

    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 26, nullable = false, updatable = false)
    private String id;

    @Column(name = "user_id", length = 64, nullable = false, updatable = false)
    private String userId;

    @Column(name = "idem_key", nullable = false, updatable = false)
    private UUID idemKey;

    @Column(name = "from_account", length = 32, nullable = false, updatable = false)
    private String fromAccount;

    @Column(name = "to_account", length = 32, nullable = false, updatable = false)
    private String toAccount;

    @Column(name = "amount", precision = 19, scale = 2, nullable = false, updatable = false)
    private BigDecimal amount;

    @Column(name = "fee", precision = 19, scale = 2, nullable = false, updatable = false)
    private BigDecimal fee;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", length = 3, nullable = false, updatable = false)
    private String currency;

    @Column(name = "description", length = 255, updatable = false)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 24, nullable = false)
    private TransferStatus status;

    @Column(name = "core_txn_id", length = 64)
    private String coreTxnId;

    @Column(name = "fail_code", length = 64)
    private String failCode;

    @Column(name = "next_check_at")
    private Instant nextCheckAt;

    @Column(name = "check_attempts", nullable = false)
    private int checkAttempts;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Transfer() {
    }

    public static Transfer initiateProcessing(
            String id,
            String userId,
            UUID idemKey,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            BigDecimal fee,
            String currency,
            String description,
            Instant now,
            Instant nextCheckAt
    ) {
        Transfer t = new Transfer();
        t.id = id;
        t.userId = userId;
        t.idemKey = idemKey;
        t.fromAccount = fromAccount;
        t.toAccount = toAccount;
        t.amount = amount;
        t.fee = fee;
        t.currency = currency;
        t.description = description;
        t.status = TransferStatus.PROCESSING;
        t.nextCheckAt = nextCheckAt;
        t.checkAttempts = 0;
        t.createdAt = now;
        t.updatedAt = now;
        return t;
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public UUID getIdemKey() {
        return idemKey;
    }

    public String getFromAccount() {
        return fromAccount;
    }

    public String getToAccount() {
        return toAccount;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getFee() {
        return fee;
    }

    public String getCurrency() {
        return currency;
    }

    public String getDescription() {
        return description;
    }

    public TransferStatus getStatus() {
        return status;
    }

    public String getCoreTxnId() {
        return coreTxnId;
    }

    public String getFailCode() {
        return failCode;
    }

    public Instant getNextCheckAt() {
        return nextCheckAt;
    }

    public int getCheckAttempts() {
        return checkAttempts;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
