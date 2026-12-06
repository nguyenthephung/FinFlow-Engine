package io.finflow.payment.infrastructure;

import io.finflow.payment.domain.OutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, String> {

    List<OutboxEvent> findByAggregateIdOrderByCreatedAtAsc(String aggregateId);
}
