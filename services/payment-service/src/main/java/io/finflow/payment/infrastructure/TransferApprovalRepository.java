package io.finflow.payment.infrastructure;

import io.finflow.payment.domain.ApprovalStatus;
import io.finflow.payment.domain.TransferApproval;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;

public interface TransferApprovalRepository extends JpaRepository<TransferApproval, String> {

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE transfer_approval
            SET from_account = :fromAccount,
                to_account = :toAccount,
                amount = :amount,
                currency = :currency,
                description = :description,
                version = version + 1,
                updated_at = now()
            WHERE id = :id
              AND status IN ('DRAFT', 'RETURNED')
              AND version = :expectedVersion
              AND maker_id = :makerId
            """, nativeQuery = true)
    int updateDraftOrReturned(
            @Param("id") String id,
            @Param("makerId") String makerId,
            @Param("expectedVersion") long expectedVersion,
            @Param("fromAccount") String fromAccount,
            @Param("toAccount") String toAccount,
            @Param("amount") BigDecimal amount,
            @Param("currency") String currency,
            @Param("description") String description
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE transfer_approval
            SET status = 'PENDING_APPROVAL',
                submitted_at = now(),
                version = version + 1,
                updated_at = now()
            WHERE id = :id
              AND status = :expectedStatus
              AND version = :expectedVersion
              AND maker_id = :makerId
            """, nativeQuery = true)
    int submitForApproval(
            @Param("id") String id,
            @Param("makerId") String makerId,
            @Param("expectedStatus") String expectedStatus,
            @Param("expectedVersion") long expectedVersion
    );

    /**
     * Optimistic-lock + state + maker_id <> checker_id guarded update for Checker decisions
     * (APPROVED, REJECTED, RETURNED).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE transfer_approval
            SET status = :targetStatus,
                checker_id = :checkerId,
                decision_reason = :reason,
                decided_at = now(),
                version = version + 1,
                updated_at = now()
            WHERE id = :id
              AND status = 'PENDING_APPROVAL'
              AND version = :expectedVersion
              AND maker_id <> :checkerId
            """, nativeQuery = true)
    int decideApproval(
            @Param("id") String id,
            @Param("expectedVersion") long expectedVersion,
            @Param("targetStatus") String targetStatus,
            @Param("checkerId") String checkerId,
            @Param("reason") String reason
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE transfer_approval
            SET transfer_id = :transferId,
                version = version + 1,
                updated_at = now()
            WHERE id = :id
              AND transfer_id IS NULL
            """, nativeQuery = true)
    int linkTransferId(
            @Param("id") String id,
            @Param("transferId") String transferId
    );

    @Query("""
            SELECT a FROM TransferApproval a
            WHERE (:status IS NULL OR a.status = :status)
              AND (:makerId IS NULL OR a.makerId = :makerId)
            ORDER BY a.createdAt DESC
            """)
    Page<TransferApproval> findFiltered(
            @Param("status") ApprovalStatus status,
            @Param("makerId") String makerId,
            Pageable pageable
    );
}
