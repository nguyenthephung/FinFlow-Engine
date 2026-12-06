package io.finflow.payment.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        prefix = "finflow.reconciler",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class ReconcilerScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReconcilerScheduler.class);

    private final ReconcilerService reconcilerService;

    public ReconcilerScheduler(ReconcilerService reconcilerService) {
        this.reconcilerService = reconcilerService;
    }

    @Scheduled(fixedDelayString = "${finflow.reconciler.poll-interval-ms:3000}")
    public void pollAndReconcile() {
        try {
            reconcilerService.runOnce();
        } catch (Exception ex) {
            log.error("Reconciler scheduled cycle failed", ex);
        }
    }
}
