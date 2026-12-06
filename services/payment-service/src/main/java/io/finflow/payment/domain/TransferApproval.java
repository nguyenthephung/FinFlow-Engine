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
@Table(name = "transfer_approval")
public class TransferApproval {

    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 26, nullable = false, updatable = false)
    private String id;

    @Column(name = "maker_id", length = 64, nullable = false, updatable = false)
    private String makerId;

    @Column(name = "checker_id", length = 64)
    private String checkerId;

    @Column(name = "from_account", length = 32, nullable = false)
    private String fromAccount;

    @Column(name = "to_account", length = 32, nullable = false)
    private String toAccount;

    @Column(name = "amount", precision = 19, scale = 2, nullable = false)
    private BigDecimal amount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", length = 3, nullable = false)
    private String currency;

    @Column(name = "description", length = 255)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 24, nullable = false)
    private ApprovalStatus status;

    @Column(name = "decision_reason", length = 255)
    private String decisionReason;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "transfer_id", length = 26)
    private String transferId;

    @Column(name = "transfer_idem_key", nullable = false, updatable = false)
    private UUID transferIdemKey;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    protected TransferApproval() {
    }

    public static TransferApproval create(
            String id,
            String makerId,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String currency,
            String description,
            boolean submitImmediately,
            UUID transferIdemKey,
            Instant now
    ) {
        TransferApproval approval = new TransferApproval();
        approval.id = id;
        approval.makerId = makerId;
        approval.fromAccount = fromAccount;
        approval.toAccount = toAccount;
        approval.amount = amount;
        approval.currency = currency;
        approval.description = description;
        approval.status = submitImmediately ? ApprovalStatus.PENDING_APPROVAL : ApprovalStatus.DRAFT;
        approval.transferIdemKey = transferIdemKey;
        approval.createdAt = now;
        approval.updatedAt = now;
        approval.submittedAt = submitImmediately ? now : null;
        return approval;
    }

    public String getId() {
        return id;
    }

    public String getMakerId() {
        return makerId;
    }

    public String getCheckerId() {
        return checkerId;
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

    public ApprovalStatus getStatus() {
        return status;
    }

    public String getDecisionReason() {
        return decisionReason;
    }

    public String getTransferId() {
        return transferId;
    }

    public UUID getTransferIdemKey() {
        return transferIdemKey;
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

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }
}
