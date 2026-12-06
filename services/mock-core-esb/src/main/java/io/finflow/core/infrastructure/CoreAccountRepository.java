package io.finflow.core.infrastructure;

import io.finflow.core.domain.CoreAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;

public interface CoreAccountRepository extends JpaRepository<CoreAccount, String> {

    List<CoreAccount> findAllByOrderByAccountNoAsc();

    /**
     * Locks both accounts in ascending account_no order to eliminate bidirectional deadlocks.
     */
    @Query(value = """
            SELECT *
            FROM core_account
            WHERE account_no IN (:firstAccount, :secondAccount)
            ORDER BY account_no ASC
            FOR UPDATE
            """, nativeQuery = true)
    List<CoreAccount> lockAccountsInOrder(
            @Param("firstAccount") String firstAccount,
            @Param("secondAccount") String secondAccount
    );

    /**
     * Source-of-truth conditional debit: prevents negative balances under any concurrency.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE core_account
            SET balance = balance - :amount,
                version = version + 1,
                updated_at = now()
            WHERE account_no = :fromAccount
              AND balance >= :amount
            """, nativeQuery = true)
    int debitIfSufficient(
            @Param("fromAccount") String fromAccount,
            @Param("amount") BigDecimal amount
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE core_account
            SET balance = balance + :amount,
                version = version + 1,
                updated_at = now()
            WHERE account_no = :toAccount
            """, nativeQuery = true)
    int credit(
            @Param("toAccount") String toAccount,
            @Param("amount") BigDecimal amount
    );
}
