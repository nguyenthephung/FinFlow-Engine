package io.finflow.payment.api;

import io.finflow.payment.application.OutboxRelayRunSummary;
import io.finflow.payment.application.OutboxRelayService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/outbox")
public class OutboxController {

    private static final Logger log = LoggerFactory.getLogger(OutboxController.class);

    private final OutboxRelayService outboxRelayService;

    public OutboxController(OutboxRelayService outboxRelayService) {
        this.outboxRelayService = outboxRelayService;
    }

    @PostMapping("/relay-once")
    public ResponseEntity<OutboxRelayRunSummary> relayOnce() {
        log.info("Manual outbox relay cycle triggered");
        return ResponseEntity.ok(outboxRelayService.relayOnce());
    }
}
