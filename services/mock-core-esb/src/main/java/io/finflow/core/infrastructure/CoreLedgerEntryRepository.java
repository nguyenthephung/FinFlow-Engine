package io.finflow.core.infrastructure;

import io.finflow.core.domain.CoreLedgerEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface CoreLedgerEntryRepository extends JpaRepository<CoreLedgerEntry, String> {

    Optional<CoreLedgerEntry> findByExternalRef(String externalRef);
}
