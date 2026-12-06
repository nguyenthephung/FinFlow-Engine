package io.finflow.core.api;

import io.finflow.core.application.CoreStatementPage;
import io.finflow.core.application.CoreTransferService;
import io.finflow.core.domain.CoreValidationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/core/statements")
public class CoreStatementController {

    private final CoreTransferService transferService;

    public CoreStatementController(CoreTransferService transferService) {
        this.transferService = transferService;
    }

    @GetMapping
    public ResponseEntity<CoreStatementResponse> getStatements(
            @RequestParam("date") String dateRaw,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "500") int size
    ) {
        LocalDate date = parseIsoDate(dateRaw);
        CoreStatementPage result = transferService.getDailyStatements(date, page, size);
        return ResponseEntity.ok(CoreStatementResponse.from(result));
    }

    private LocalDate parseIsoDate(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new CoreValidationException("Query parameter 'date' must be in ISO format YYYY-MM-DD");
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw new CoreValidationException("Invalid 'date' parameter; expected ISO format YYYY-MM-DD");
        }
    }
}
