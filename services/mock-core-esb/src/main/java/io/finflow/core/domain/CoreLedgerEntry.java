package io.finflow.core.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "core_ledger_entry")
public class CoreLedgerEntry {

    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 26, nullable = false, updatable = false)
    private String id;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "external_ref", length = 26, nullable = false, unique = true, updatable = false)
    private String externalRef;

    @Column(name = "core_txn_id", length = 64, nullable = false, unique = true, updatable = false)
    private String coreTxnId;

    @Column(name = "from_account", length = 32, nullable = false, updatable = false)
    private String fromAccount;

    @Column(name = "to_account", length = 32, nullable = false, updatable = false)
    private String toAccount;

    @Column(name = "amount", precision = 19, scale = 2, nullable = false, updatable = false)
    private BigDecimal amount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", length = 3, nullable = false, updatable = false)
    private String currency;

    @Column(name = "description", length = 255, updatable = false)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 16, nullable = false)
    private LedgerStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CoreLedgerEntry() {
    }

    public static CoreLedgerEntry posted(
            String id,
            String externalRef,
            String coreTxnId,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String currency,
            String description,
            Instant createdAt
    ) {
        CoreLedgerEntry entry = new CoreLedgerEntry();
        entry.id = Objects.requireNonNull(id, "id must not be null");
        entry.externalRef = Objects.requireNonNull(externalRef, "externalRef must not be null");
        entry.coreTxnId = Objects.requireNonNull(coreTxnId, "coreTxnId must not be null");
        entry.fromAccount = Objects.requireNonNull(fromAccount, "fromAccount must not be null");
        entry.toAccount = Objects.requireNonNull(toAccount, "toAccount must not be null");
        entry.amount = Objects.requireNonNull(amount, "amount must not be null");
        entry.currency = Objects.requireNonNull(currency, "currency must not be null");
        entry.description = description;
        entry.status = LedgerStatus.POSTED;
        entry.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        return entry;
    }

    public boolean matchesTransfer(String from, String to, BigDecimal expectedAmount, String expectedCurrency) {
        return Objects.equals(this.fromAccount, from)
                && Objects.equals(this.toAccount, to)
                && this.amount.compareTo(expectedAmount) == 0
                && Objects.equals(this.currency, expectedCurrency);
    }

    public String getId() {
        return id;
    }

    public String getExternalRef() {
        return externalRef;
    }

    public String getCoreTxnId() {
        return coreTxnId;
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

    public String getCurrency() {
        return currency;
    }

    public String getDescription() {
        return description;
    }

    public LedgerStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
