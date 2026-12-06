package io.finflow.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "finflow.eod-recon")
public record EodReconProperties(
        boolean enabled,
        String cron,
        int corePageSize
) {
    public EodReconProperties {
        if (cron == null || cron.isBlank()) {
            cron = "0 5 0 * * *";
        }
        if (corePageSize <= 0 || corePageSize > 2000) {
            corePageSize = 500;
        }
    }
}
