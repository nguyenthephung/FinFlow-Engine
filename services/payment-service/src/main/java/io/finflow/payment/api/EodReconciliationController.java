package io.finflow.payment.api;

import io.finflow.payment.application.EodReconciliationService;
import io.finflow.payment.application.EodReconciliationSummary;
import io.finflow.payment.application.EodReconciliationTxService;
import io.finflow.payment.domain.PaymentValidationException;
import io.finflow.payment.domain.ReconException;
import io.finflow.payment.domain.ReconExceptionStatus;
import io.finflow.payment.domain.ReconExceptionType;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/api/v1/reconciliation")
public class EodReconciliationController {

    private static final Logger log = LoggerFactory.getLogger(EodReconciliationController.class);
    private static final int MAX_PAGE_SIZE = 100;

    private final EodReconciliationService eodReconciliationService;
    private final EodReconciliationTxService eodReconciliationTxService;

    public EodReconciliationController(
            EodReconciliationService eodReconciliationService,
            EodReconciliationTxService eodReconciliationTxService
    ) {
        this.eodReconciliationService = eodReconciliationService;
        this.eodReconciliationTxService = eodReconciliationTxService;
    }

    @PostMapping("/eod")
    public ResponseEntity<EodReconciliationSummary> triggerEod(
            @RequestParam(name = "date", required = false) String dateRaw,
            @RequestHeader(name = "X-Operator-Id", required = false, defaultValue = "MANUAL_TRIGGER") String operatorId
    ) {
        LocalDate reconDate = parseOptionalDate(dateRaw);
        log.info("Manual EOD reconciliation triggered date={} operatorId={}", reconDate, operatorId);
        return ResponseEntity.ok(eodReconciliationService.runForDate(reconDate, operatorId));
    }

    @GetMapping("/exceptions")
    public ResponseEntity<ReconExceptionPageResponse> listExceptions(
            @RequestParam(name = "date", required = false) String dateRaw,
            @RequestParam(name = "status", required = false) ReconExceptionStatus status,
            @RequestParam(name = "type", required = false) ReconExceptionType type,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size
    ) {
        if (page < 0) {
            throw new PaymentValidationException("Query parameter 'page' must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new PaymentValidationException("Query parameter 'size' must be between 1 and " + MAX_PAGE_SIZE);
        }
        LocalDate date = parseOptionalDate(dateRaw);
        PageRequest pageable = PageRequest.of(
                page,
                size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))
        );
        Page<ReconException> result = eodReconciliationTxService.listExceptions(date, status, type, pageable);
        return ResponseEntity.ok(ReconExceptionPageResponse.from(result));
    }

    @PatchMapping("/exceptions/{id}")
    public ResponseEntity<ReconExceptionResponse> updateExceptionStatus(
            @PathVariable("id") String id,
            @RequestHeader("X-Operator-Id") String operatorId,
            @Valid @RequestBody UpdateReconExceptionRequest request
    ) {
        if (operatorId == null || operatorId.isBlank()) {
            throw new PaymentValidationException("Header 'X-Operator-Id' must not be blank");
        }
        ReconException updated = eodReconciliationTxService.updateExceptionStatus(
                id,
                request.status(),
                request.resolutionNote(),
                operatorId.trim()
        );
        return ResponseEntity.ok(ReconExceptionResponse.from(updated));
    }

    private LocalDate parseOptionalDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw new PaymentValidationException("Invalid 'date' parameter; expected ISO format YYYY-MM-DD");
        }
    }
}
