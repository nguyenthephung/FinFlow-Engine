package io.finflow.audit.application;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AuditKafkaConsumer {

    private final AuditBatchWriterService batchWriterService;

    public AuditKafkaConsumer(AuditBatchWriterService batchWriterService) {
        this.batchWriterService = batchWriterService;
    }

    @KafkaListener(
            id = "audit-worm-writer",
            groupId = "audit-worm-writer",
            topics = "${finflow.audit.topic:audit.events}",
            containerFactory = "auditBatchListenerContainerFactory"
    )
    public void onAuditEventsBatch(List<ConsumerRecord<String, String>> records, Acknowledgment acknowledgment) {
        batchWriterService.processBatch(records);
        acknowledgment.acknowledge();
    }
}
