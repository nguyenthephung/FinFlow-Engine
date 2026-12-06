package io.finflow.core.application;

import io.finflow.core.domain.AccountMasker;
import io.finflow.core.domain.ChaosConfig;
import io.finflow.core.domain.ChaosMode;
import io.finflow.core.domain.CoreAccount;
import io.finflow.core.domain.CoreAccountNotFoundException;
import io.finflow.core.domain.CoreLedgerEntry;
import io.finflow.core.domain.CoreSystemUnavailableException;
import io.finflow.core.domain.CoreTransactionNotFoundException;
import io.finflow.core.domain.CoreValidationException;
import io.finflow.core.infrastructure.CoreAccountRepository;
import io.finflow.core.infrastructure.CoreLedgerEntryRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

/**
 * Orchestrates mock-core-esb transfers with Chaos injection strictly OUTSIDE the DB transaction.
 */
@Service
public class CoreTransferService {

    private static final Logger log = LoggerFactory.getLogger(CoreTransferService.class);

    private final CoreLedgerTxService ledgerTxService;
    private final CoreAccountRepository accountRepository;
    private final CoreLedgerEntryRepository ledgerRepository;
    private final ChaosService chaosService;
    private final Counter postedFreshCounter;
    private final Counter postedReplayCounter;

    public CoreTransferService(
            CoreLedgerTxService ledgerTxService,
            CoreAccountRepository accountRepository,
            CoreLedgerEntryRepository ledgerRepository,
            ChaosService chaosService,
            MeterRegistry meterRegistry
    ) {
        this.ledgerTxService = ledgerTxService;
        this.accountRepository = accountRepository;
        this.ledgerRepository = ledgerRepository;
        this.chaosService = chaosService;
        this.postedFreshCounter = Counter.builder("finflow.core.ledger.posted")
                .description("Number of core ledger transfer responses")
                .tag("replay", "false")
                .register(meterRegistry);
        this.postedReplayCounter = Counter.builder("finflow.core.ledger.posted")
                .description("Number of core ledger transfer responses")
                .tag("replay", "true")
                .register(meterRegistry);
    }

    public CoreTransferResult executeTransfer(CoreTransferCommand cmd) {
        validateCommand(cmd);

        ChaosConfig chaos = chaosService.getConfig();
        if (chaos.mode() == ChaosMode.CORE_DOWN) {
            log.warn("Chaos CORE_DOWN rejecting transfer externalRef={}", cmd.externalRef());
            throw new CoreSystemUnavailableException();
        }
        if (chaos.mode() == ChaosMode.HIGH_LATENCY && chaos.delayMs() > 0) {
            log.info("Chaos HIGH_LATENCY sleeping delayMs={} before debit externalRef={}", chaos.delayMs(), cmd.externalRef());
            chaosService.sleep(chaos.delayMs());
        }

        CoreTransferResult result;
        try {
            result = ledgerTxService.postDoubleEntry(cmd);
        } catch (DataIntegrityViolationException ex) {
            result = ledgerTxService.resolveConcurrentDuplicate(cmd)
                    .orElseThrow(() -> ex);
        }

        if (result.idempotentReplay()) {
            postedReplayCounter.increment();
        } else {
            postedFreshCounter.increment();
        }

        // Chaos TIMEOUT_AFTER_DEBIT: DB transaction is already COMMITTED; now delay HTTP response.
        if (chaos.mode() == ChaosMode.TIMEOUT_AFTER_DEBIT && chaos.delayMs() > 0) {
            log.warn(
                    "Chaos TIMEOUT_AFTER_DEBIT committed externalRef={} coreTxnId={} — sleeping delayMs={}",
                    result.externalRef(),
                    result.coreTxnId(),
                    chaos.delayMs()
            );
            chaosService.sleep(chaos.delayMs());
        }

        return result;
    }

    public CoreLedgerEntry findTransferByExternalRef(String externalRef) {
        if (externalRef == null || externalRef.isBlank()) {
            throw new CoreValidationException("Query parameter 'ref' must not be blank");
        }
        ChaosConfig chaos = chaosService.getConfig();
        if (chaos.mode() == ChaosMode.CORE_DOWN) {
            log.warn("Chaos CORE_DOWN rejecting inquiry externalRef={}", externalRef);
            throw new CoreSystemUnavailableException();
        }
        return ledgerRepository.findByExternalRef(externalRef.trim())
                .orElseThrow(() -> new CoreTransactionNotFoundException(externalRef.trim()));
    }

    public CoreStatementPage getDailyStatements(LocalDate date, int page, int size) {
        if (date == null) {
            throw new CoreValidationException("Query parameter 'date' is required (YYYY-MM-DD)");
        }
        if (page < 0) {
            throw new CoreValidationException("Query parameter 'page' must be >= 0");
        }
        if (size < 1 || size > 2000) {
            throw new CoreValidationException("Query parameter 'size' must be between 1 and 2000");
        }
        ChaosConfig chaos = chaosService.getConfig();
        if (chaos.mode() == ChaosMode.CORE_DOWN) {
            log.warn("Chaos CORE_DOWN rejecting daily statements request date={}", date);
            throw new CoreSystemUnavailableException();
        }

        Instant startOfDayUtc = date.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant endOfDayUtc = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        Page<CoreLedgerEntry> resultPage = ledgerRepository
                .findByCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAtAscIdAsc(
                        startOfDayUtc,
                        endOfDayUtc,
                        PageRequest.of(page, size)
                );

        BigDecimal totalAmount = ledgerRepository.sumAmountByCreatedAtRange(startOfDayUtc, endOfDayUtc);
        BigDecimal scaledTotal = (totalAmount == null ? BigDecimal.ZERO : totalAmount)
                .setScale(2, RoundingMode.HALF_UP);

        return new CoreStatementPage(
                date,
                "VND",
                resultPage.getTotalElements(),
                scaledTotal,
                page,
                size,
                resultPage.hasNext(),
                resultPage.getContent()
        );
    }

    public List<CoreAccount> listAccounts() {
        return accountRepository.findAllByOrderByAccountNoAsc();
    }

    public CoreAccount getAccount(String accountNo) {
        return accountRepository.findById(accountNo)
                .orElseThrow(() -> new CoreAccountNotFoundException(AccountMasker.mask(accountNo)));
    }

    private void validateCommand(CoreTransferCommand cmd) {
        if (cmd.externalRef() == null || cmd.externalRef().isBlank() || cmd.externalRef().length() != 26) {
            throw new CoreValidationException("Header X-External-Ref must be a 26-character ULID");
        }
        if (Objects.equals(cmd.fromAccount(), cmd.toAccount())) {
            throw new CoreValidationException("fromAccount and toAccount must be different");
        }
        if (!"VND".equals(cmd.currency())) {
            throw new CoreValidationException("Unsupported currency; only VND is supported");
        }
    }
}
