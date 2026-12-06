package io.finflow.payment.api;

import io.finflow.payment.application.ReconcilerRunSummary;
import io.finflow.payment.application.ReconcilerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reconciler")
public class ReconcilerController {

    private static final Logger log = LoggerFactory.getLogger(ReconcilerController.class);

    private final ReconcilerService reconcilerService;

    public ReconcilerController(ReconcilerService reconcilerService) {
        this.reconcilerService = reconcilerService;
    }

    @PostMapping("/run-once")
    public ResponseEntity<ReconcilerRunSummary> runOnce(
            @RequestHeader(value = "X-Operator-Id", required = false, defaultValue = "MANUAL_TRIGGER") String operatorId
    ) {
        log.info("Manual reconciler cycle triggered operatorId={}", operatorId);
        return ResponseEntity.ok(reconcilerService.runOnce());
    }
}
