package io.finflow.core.infrastructure;

import io.finflow.core.domain.CoreLedgerEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

public interface CoreLedgerEntryRepository extends JpaRepository<CoreLedgerEntry, String> {

    Optional<CoreLedgerEntry> findByExternalRef(String externalRef);

    Page<CoreLedgerEntry> findByCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAtAscIdAsc(
            Instant startInclusive,
            Instant endExclusive,
            Pageable pageable
    );

    @Query("""
            SELECT COALESCE(SUM(e.amount), 0)
            FROM CoreLedgerEntry e
            WHERE e.createdAt >= :startInclusive
              AND e.createdAt < :endExclusive
            """)
    BigDecimal sumAmountByCreatedAtRange(
            @Param("startInclusive") Instant startInclusive,
            @Param("endExclusive") Instant endExclusive
    );
}
