package io.finflow.core.application;

import com.github.f4b6a3.ulid.UlidCreator;
import io.finflow.core.domain.AccountMasker;
import io.finflow.core.domain.CoreAccount;
import io.finflow.core.domain.CoreAccountInactiveException;
import io.finflow.core.domain.CoreAccountNotFoundException;
import io.finflow.core.domain.CoreExternalRefConflictException;
import io.finflow.core.domain.CoreInsufficientFundsException;
import io.finflow.core.domain.CoreLedgerEntry;
import io.finflow.core.infrastructure.CoreAccountRepository;
import io.finflow.core.infrastructure.CoreLedgerEntryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class CoreLedgerTxService {

    private static final Logger log = LoggerFactory.getLogger(CoreLedgerTxService.class);

    private final CoreAccountRepository accountRepository;
    private final CoreLedgerEntryRepository ledgerRepository;

    public CoreLedgerTxService(
            CoreAccountRepository accountRepository,
            CoreLedgerEntryRepository ledgerRepository
    ) {
        this.accountRepository = accountRepository;
        this.ledgerRepository = ledgerRepository;
    }

    @Transactional
    public CoreTransferResult postDoubleEntry(CoreTransferCommand cmd) {
        BigDecimal normalizedAmount = cmd.amount().setScale(2, RoundingMode.HALF_UP);

        Optional<CoreLedgerEntry> existing = ledgerRepository.findByExternalRef(cmd.externalRef());
        if (existing.isPresent()) {
            return verifyAndBuildReplay(existing.get(), cmd, normalizedAmount);
        }

        // Lock accounts in ascending account_no order to eliminate deadlocks on A->B / B->A
        String firstAcc = cmd.fromAccount().compareTo(cmd.toAccount()) < 0 ? cmd.fromAccount() : cmd.toAccount();
        String secondAcc = cmd.fromAccount().compareTo(cmd.toAccount()) < 0 ? cmd.toAccount() : cmd.fromAccount();

        List<CoreAccount> lockedAccounts = accountRepository.lockAccountsInOrder(firstAcc, secondAcc);
        Map<String, CoreAccount> byAccountNo = lockedAccounts.stream()
                .collect(Collectors.toMap(CoreAccount::getAccountNo, Function.identity()));

        CoreAccount fromAcc = byAccountNo.get(cmd.fromAccount());
        if (fromAcc == null) {
            throw new CoreAccountNotFoundException(AccountMasker.mask(cmd.fromAccount()));
        }
        CoreAccount toAcc = byAccountNo.get(cmd.toAccount());
        if (toAcc == null) {
            throw new CoreAccountNotFoundException(AccountMasker.mask(cmd.toAccount()));
        }

        if (!fromAcc.isActive()) {
            throw new CoreAccountInactiveException(AccountMasker.mask(fromAcc.getAccountNo()), fromAcc.getStatus());
        }
        if (!toAcc.isActive()) {
            throw new CoreAccountInactiveException(AccountMasker.mask(toAcc.getAccountNo()), toAcc.getStatus());
        }

        int debited = accountRepository.debitIfSufficient(cmd.fromAccount(), normalizedAmount);
        if (debited == 0) {
            throw new CoreInsufficientFundsException(AccountMasker.mask(cmd.fromAccount()));
        }

        int credited = accountRepository.credit(cmd.toAccount(), normalizedAmount);
        if (credited != 1) {
            throw new IllegalStateException("Expected 1 credited account row, got " + credited);
        }

        String ledgerId = UlidCreator.getMonotonicUlid().toString();
        String coreTxnId = "CORE-" + UlidCreator.getMonotonicUlid().toString();
        CoreLedgerEntry entry = CoreLedgerEntry.posted(
                ledgerId,
                cmd.externalRef(),
                coreTxnId,
                cmd.fromAccount(),
                cmd.toAccount(),
                normalizedAmount,
                cmd.currency(),
                cmd.description(),
                Instant.now()
        );
        ledgerRepository.saveAndFlush(entry);

        log.info(
                "Core ledger posted externalRef={} coreTxnId={} from={} to={} amount={} {}",
                entry.getExternalRef(),
                entry.getCoreTxnId(),
                AccountMasker.mask(entry.getFromAccount()),
                AccountMasker.mask(entry.getToAccount()),
                entry.getAmount(),
                entry.getCurrency()
        );
        return CoreTransferResult.from(entry, false);
    }

    @Transactional(readOnly = true)
    public Optional<CoreTransferResult> resolveConcurrentDuplicate(CoreTransferCommand cmd) {
        BigDecimal normalizedAmount = cmd.amount().setScale(2, RoundingMode.HALF_UP);
        return ledgerRepository.findByExternalRef(cmd.externalRef())
                .map(entry -> verifyAndBuildReplay(entry, cmd, normalizedAmount));
    }

    private CoreTransferResult verifyAndBuildReplay(
            CoreLedgerEntry existing,
            CoreTransferCommand cmd,
            BigDecimal normalizedAmount
    ) {
        if (!existing.matchesTransfer(cmd.fromAccount(), cmd.toAccount(), normalizedAmount, cmd.currency())) {
            log.warn("External ref conflict externalRef={}", cmd.externalRef());
            throw new CoreExternalRefConflictException(cmd.externalRef());
        }
        log.info(
                "Core ledger idempotent replay externalRef={} coreTxnId={} from={} to={} amount={} {}",
                existing.getExternalRef(),
                existing.getCoreTxnId(),
                AccountMasker.mask(existing.getFromAccount()),
                AccountMasker.mask(existing.getToAccount()),
                existing.getAmount(),
                existing.getCurrency()
        );
        return CoreTransferResult.from(existing, true);
    }
}
