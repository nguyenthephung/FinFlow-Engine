package io.finflow.payment.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * Ensures W3C traceparent & traceId are present in MDC for structured logs, outbox_event.trace_id,
 * and outbound propagation to mock-core-esb.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceContextFilter extends OncePerRequestFilter {

    public static final String TRACEPARENT_HEADER = "traceparent";
    public static final String MDC_TRACE_ID = "traceId";
    public static final String MDC_TRACEPARENT = "traceparent";

    private static final SecureRandom RANDOM = new SecureRandom();

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String incoming = request.getHeader(TRACEPARENT_HEADER);
        String traceId = extractTraceId(incoming);
        String traceparent;
        if (traceId == null) {
            traceId = randomHex(16);
            String spanId = randomHex(8);
            traceparent = "00-" + traceId + "-" + spanId + "-01";
        } else {
            traceparent = incoming.trim();
        }

        MDC.put(MDC_TRACE_ID, traceId);
        MDC.put(MDC_TRACEPARENT, traceparent);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_TRACE_ID);
            MDC.remove(MDC_TRACEPARENT);
        }
    }

    private String extractTraceId(String traceparent) {
        if (traceparent == null || traceparent.isBlank()) {
            return null;
        }
        String[] parts = traceparent.trim().split("-");
        if (parts.length == 4 && parts[1].length() == 32) {
            return parts[1];
        }
        return null;
    }

    private String randomHex(int byteLength) {
        return generateRandomHex(byteLength);
    }

    public static TraceContext newTraceContext() {
        String traceId = generateRandomHex(16);
        String spanId = generateRandomHex(8);
        return new TraceContext(traceId, "00-" + traceId + "-" + spanId + "-01");
    }

    public static String buildTraceparent(String traceId) {
        String normalizedTraceId = (traceId != null && traceId.length() == 32 && isHex(traceId))
                ? traceId.toLowerCase()
                : generateRandomHex(16);
        String spanId = generateRandomHex(8);
        return "00-" + normalizedTraceId + "-" + spanId + "-01";
    }

    private static boolean isHex(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) {
                return false;
            }
        }
        return true;
    }

    private static String generateRandomHex(int byteLength) {
        byte[] bytes = new byte[byteLength];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    public record TraceContext(String traceId, String traceparent) {
    }
}
