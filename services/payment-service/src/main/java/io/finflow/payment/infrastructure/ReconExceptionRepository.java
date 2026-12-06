package io.finflow.payment.infrastructure;

import io.finflow.payment.domain.ReconException;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;

public interface ReconExceptionRepository
        extends JpaRepository<ReconException, String>, JpaSpecificationExecutor<ReconException> {

    /**
     * Idempotent insert guarded by UNIQUE (recon_date, transfer_id, type).
     * Returns 1 if newly inserted, 0 if an identical exception already exists.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO recon_exception (
                id, recon_date, transfer_id, type,
                our_status, core_status, our_amount, core_amount, core_txn_id,
                status, version, created_at, updated_at
            )
            VALUES (
                :id, :reconDate, :transferId, :type,
                :ourStatus, :coreStatus, :ourAmount, :coreAmount, :coreTxnId,
                'OPEN', 0, now(), now()
            )
            ON CONFLICT (recon_date, transfer_id, type) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") String id,
            @Param("reconDate") LocalDate reconDate,
            @Param("transferId") String transferId,
            @Param("type") String type,
            @Param("ourStatus") String ourStatus,
            @Param("coreStatus") String coreStatus,
            @Param("ourAmount") BigDecimal ourAmount,
            @Param("coreAmount") BigDecimal coreAmount,
            @Param("coreTxnId") String coreTxnId
    );

    /**
     * Optimistic-lock + state-guarded status transition update.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE recon_exception
            SET status = :targetStatus,
                resolution_note = :resolutionNote,
                version = version + 1,
                updated_at = now()
            WHERE id = :id
              AND status = :expectedStatus
              AND version = :expectedVersion
            """, nativeQuery = true)
    int transitionStatus(
            @Param("id") String id,
            @Param("expectedStatus") String expectedStatus,
            @Param("expectedVersion") long expectedVersion,
            @Param("targetStatus") String targetStatus,
            @Param("resolutionNote") String resolutionNote
    );
}
