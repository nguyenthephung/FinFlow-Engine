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
import java.time.LocalDate;

@Entity
@Table(name = "recon_exception")
public class ReconException {

    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 26, nullable = false, updatable = false)
    private String id;

    @Column(name = "recon_date", nullable = false, updatable = false)
    private LocalDate reconDate;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "transfer_id", length = 26, nullable = false, updatable = false)
    private String transferId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", length = 32, nullable = false, updatable = false)
    private ReconExceptionType type;

    @Column(name = "our_status", length = 24, updatable = false)
    private String ourStatus;

    @Column(name = "core_status", length = 24, updatable = false)
    private String coreStatus;

    @Column(name = "our_amount", precision = 19, scale = 2, updatable = false)
    private BigDecimal ourAmount;

    @Column(name = "core_amount", precision = 19, scale = 2, updatable = false)
    private BigDecimal coreAmount;

    @Column(name = "core_txn_id", length = 64, updatable = false)
    private String coreTxnId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 16, nullable = false)
    private ReconExceptionStatus status;

    @Column(name = "resolution_note", length = 255)
    private String resolutionNote;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ReconException() {
    }

    public static ReconException open(
            String id,
            LocalDate reconDate,
            String transferId,
            ReconExceptionType type,
            String ourStatus,
            String coreStatus,
            BigDecimal ourAmount,
            BigDecimal coreAmount,
            String coreTxnId,
            Instant now
    ) {
        ReconException ex = new ReconException();
        ex.id = id;
        ex.reconDate = reconDate;
        ex.transferId = transferId;
        ex.type = type;
        ex.ourStatus = ourStatus;
        ex.coreStatus = coreStatus;
        ex.ourAmount = ourAmount;
        ex.coreAmount = coreAmount;
        ex.coreTxnId = coreTxnId;
        ex.status = ReconExceptionStatus.OPEN;
        ex.createdAt = now;
        ex.updatedAt = now;
        return ex;
    }

    public String getId() {
        return id;
    }

    public LocalDate getReconDate() {
        return reconDate;
    }

    public String getTransferId() {
        return transferId;
    }

    public ReconExceptionType getType() {
        return type;
    }

    public String getOurStatus() {
        return ourStatus;
    }

    public String getCoreStatus() {
        return coreStatus;
    }

    public BigDecimal getOurAmount() {
        return ourAmount;
    }

    public BigDecimal getCoreAmount() {
        return coreAmount;
    }

    public String getCoreTxnId() {
        return coreTxnId;
    }

    public ReconExceptionStatus getStatus() {
        return status;
    }

    public String getResolutionNote() {
        return resolutionNote;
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
