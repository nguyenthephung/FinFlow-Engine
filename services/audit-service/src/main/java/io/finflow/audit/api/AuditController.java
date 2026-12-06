package io.finflow.audit.api;

import io.finflow.audit.application.AuditVerificationResult;
import io.finflow.audit.application.AuditVerificationService;
import io.finflow.audit.domain.AuditValidationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {

    private static final int MAX_LIMIT = 200;
    private static final Pattern SAFE_TOPIC_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]+$");

    private final AuditVerificationService verificationService;

    public AuditController(AuditVerificationService verificationService) {
        this.verificationService = verificationService;
    }

    @PostMapping("/verify")
    public ResponseEntity<AuditVerificationResult.AuditVerifyResponse> verify(
            @RequestParam(name = "topic", defaultValue = "audit.events") String topic,
            @RequestParam(name = "partition", required = false) Integer partition
    ) {
        String validatedTopic = validateTopic(topic);
        if (partition != null && partition < 0) {
            throw new AuditValidationException("Query parameter 'partition' must be >= 0");
        }
        return ResponseEntity.ok(verificationService.verify(validatedTopic, partition));
    }

    @GetMapping("/chain")
    public ResponseEntity<AuditVerificationResult.AuditChainResponse> getChain(
            @RequestParam(name = "topic", defaultValue = "audit.events") String topic,
            @RequestParam(name = "partition", required = false) Integer partition,
            @RequestParam(name = "aggregateId", required = false) String aggregateId,
            @RequestParam(name = "limit", defaultValue = "50") int limit
    ) {
        String validatedTopic = validateTopic(topic);
        if (partition != null && partition < 0) {
            throw new AuditValidationException("Query parameter 'partition' must be >= 0");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new AuditValidationException("Query parameter 'limit' must be between 1 and " + MAX_LIMIT);
        }
        return ResponseEntity.ok(verificationService.getChain(validatedTopic, partition, aggregateId, limit));
    }

    private String validateTopic(String topic) {
        if (topic == null || topic.isBlank()) {
            throw new AuditValidationException("Query parameter 'topic' must not be blank");
        }
        String trimmed = topic.trim();
        if (trimmed.contains("..") || !SAFE_TOPIC_PATTERN.matcher(trimmed).matches()) {
            throw new AuditValidationException("Query parameter 'topic' contains invalid characters");
        }
        return trimmed;
    }
}
