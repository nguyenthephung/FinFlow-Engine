package io.finflow.payment.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneOffset;

@Component
@ConditionalOnProperty(
        prefix = "finflow.eod-recon",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class EodReconciliationScheduler {

    private static final Logger log = LoggerFactory.getLogger(EodReconciliationScheduler.class);
    private static final String SYSTEM_OPERATOR = "SYSTEM_EOD_SCHEDULER";

    private final EodReconciliationService eodReconciliationService;

    public EodReconciliationScheduler(EodReconciliationService eodReconciliationService) {
        this.eodReconciliationService = eodReconciliationService;
    }

    @Scheduled(cron = "${finflow.eod-recon.cron:0 5 0 * * *}", zone = "UTC")
    public void runDailyReconciliation() {
        LocalDate targetDate = LocalDate.now(ZoneOffset.UTC).minusDays(1);
        try {
            eodReconciliationService.runForDate(targetDate, SYSTEM_OPERATOR);
        } catch (Exception ex) {
            log.error("Scheduled EOD reconciliation failed for date={}", targetDate, ex);
        }
    }
}
