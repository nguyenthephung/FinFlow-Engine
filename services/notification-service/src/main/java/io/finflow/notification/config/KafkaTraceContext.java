package io.finflow.notification.config;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.MDC;

import java.nio.charset.StandardCharsets;

/**
 * Extracts traceId / traceparent from Kafka ConsumerRecord headers and binds them to SLF4J MDC.
 */
public final class KafkaTraceContext {

    private KafkaTraceContext() {
    }

    public static Scope bind(ConsumerRecord<?, ?> record) {
        String previousTraceId = MDC.get(TraceContextFilter.MDC_TRACE_ID);
        String previousTraceparent = MDC.get(TraceContextFilter.MDC_TRACEPARENT);

        String traceparent = headerAsString(record, TraceContextFilter.TRACEPARENT_HEADER);
        String traceId = headerAsString(record, TraceContextFilter.X_TRACE_ID_HEADER);
        if ((traceId == null || traceId.isBlank()) && traceparent != null) {
            traceId = TraceContextFilter.extractTraceId(traceparent);
        }

        if (traceId != null && !traceId.isBlank()) {
            MDC.put(TraceContextFilter.MDC_TRACE_ID, traceId);
        }
        if (traceparent != null && !traceparent.isBlank()) {
            MDC.put(TraceContextFilter.MDC_TRACEPARENT, traceparent);
        }

        return new Scope(previousTraceId, previousTraceparent);
    }

    public static String headerAsString(ConsumerRecord<?, ?> record, String headerName) {
        if (record == null || record.headers() == null) {
            return null;
        }
        Header header = record.headers().lastHeader(headerName);
        if (header == null || header.value() == null) {
            return null;
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }

    public static final class Scope implements AutoCloseable {
        private final String previousTraceId;
        private final String previousTraceparent;

        private Scope(String previousTraceId, String previousTraceparent) {
            this.previousTraceId = previousTraceId;
            this.previousTraceparent = previousTraceparent;
        }

        @Override
        public void close() {
            if (previousTraceId != null) {
                MDC.put(TraceContextFilter.MDC_TRACE_ID, previousTraceId);
            } else {
                MDC.remove(TraceContextFilter.MDC_TRACE_ID);
            }
            if (previousTraceparent != null) {
                MDC.put(TraceContextFilter.MDC_TRACEPARENT, previousTraceparent);
            } else {
                MDC.remove(TraceContextFilter.MDC_TRACEPARENT);
            }
        }
    }
}
