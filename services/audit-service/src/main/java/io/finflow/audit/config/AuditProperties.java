package io.finflow.audit.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "finflow.audit")
public record AuditProperties(
        String topic,
        MinioProperties minio
) {
    public AuditProperties {
        if (topic == null || topic.isBlank()) {
            topic = "audit.events";
        }
        if (minio == null) {
            minio = new MinioProperties(
                    "http://localhost:9000",
                    "finflow",
                    "finflow_minio_pw",
                    "finflow-audit-worm",
                    "us-east-1"
            );
        }
    }

    public record MinioProperties(
            String endpoint,
            String accessKey,
            String secretKey,
            String bucket,
            String region
    ) {
        public MinioProperties {
            if (endpoint == null || endpoint.isBlank()) {
                endpoint = "http://localhost:9000";
            }
            if (bucket == null || bucket.isBlank()) {
                bucket = "finflow-audit-worm";
            }
            if (region == null || region.isBlank()) {
                region = "us-east-1";
            }
        }
    }
}
