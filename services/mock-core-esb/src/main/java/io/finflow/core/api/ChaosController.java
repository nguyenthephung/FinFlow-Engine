package io.finflow.core.api;

import io.finflow.core.application.ChaosService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/chaos/config")
public class ChaosController {

    private final ChaosService chaosService;

    public ChaosController(ChaosService chaosService) {
        this.chaosService = chaosService;
    }

    @GetMapping
    public ResponseEntity<ChaosConfigResponse> getConfig() {
        return ResponseEntity.ok(ChaosConfigResponse.from(chaosService.getConfig()));
    }

    @PostMapping
    public ResponseEntity<ChaosConfigResponse> updateConfig(@Valid @RequestBody ChaosConfigRequest request) {
        return ResponseEntity.ok(
                ChaosConfigResponse.from(chaosService.updateConfig(request.mode(), request.delayMs()))
        );
    }
}
