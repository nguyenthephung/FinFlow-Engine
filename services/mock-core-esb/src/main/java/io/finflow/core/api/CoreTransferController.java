package io.finflow.core.api;

import io.finflow.core.application.CoreTransferCommand;
import io.finflow.core.application.CoreTransferResult;
import io.finflow.core.application.CoreTransferService;
import io.finflow.core.domain.CoreLedgerEntry;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/core/transfers")
public class CoreTransferController {

    private final CoreTransferService transferService;

    public CoreTransferController(CoreTransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping
    public ResponseEntity<CoreTransferResponse> postTransfer(
            @RequestHeader("X-External-Ref") String externalRef,
            @Valid @RequestBody CoreTransferRequest request
    ) {
        CoreTransferCommand command = new CoreTransferCommand(
                externalRef.trim(),
                request.fromAccount().trim(),
                request.toAccount().trim(),
                request.amount(),
                request.resolvedCurrency(),
                request.description()
        );
        CoreTransferResult result = transferService.executeTransfer(command);
        return ResponseEntity.ok(CoreTransferResponse.from(result));
    }

    @GetMapping
    public ResponseEntity<CoreTransferInquiryResponse> getTransferByRef(
            @RequestParam("ref") String externalRef
    ) {
        CoreLedgerEntry entry = transferService.findTransferByExternalRef(externalRef);
        return ResponseEntity.ok(CoreTransferInquiryResponse.from(entry));
    }
}
