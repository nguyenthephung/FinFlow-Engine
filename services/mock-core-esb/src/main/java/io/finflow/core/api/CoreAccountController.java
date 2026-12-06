package io.finflow.core.api;

import io.finflow.core.application.CoreTransferService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/core/accounts")
public class CoreAccountController {

    private final CoreTransferService transferService;

    public CoreAccountController(CoreTransferService transferService) {
        this.transferService = transferService;
    }

    @GetMapping
    public ResponseEntity<List<CoreAccountResponse>> listAccounts() {
        List<CoreAccountResponse> accounts = transferService.listAccounts().stream()
                .map(CoreAccountResponse::from)
                .toList();
        return ResponseEntity.ok(accounts);
    }

    @GetMapping("/{accountNo}")
    public ResponseEntity<CoreAccountResponse> getAccount(@PathVariable String accountNo) {
        return ResponseEntity.ok(CoreAccountResponse.from(transferService.getAccount(accountNo)));
    }
}
