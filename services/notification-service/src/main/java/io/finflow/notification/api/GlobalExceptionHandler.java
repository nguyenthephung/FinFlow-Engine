package io.finflow.notification.api;

import io.finflow.notification.config.TraceContextFilter;
import io.finflow.notification.domain.InboxItemNotFoundException;
import io.finflow.notification.domain.NotificationValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.net.URI;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String PROBLEM_BASE_URI = "https://finflow.io/problems/";

    @ExceptionHandler(NotificationValidationException.class)
    public ProblemDetail handleValidation(NotificationValidationException ex) {
        return buildProblem(HttpStatus.BAD_REQUEST, ex.getCode(), "Validation Error", ex.getMessage());
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ProblemDetail handleMissingHeader(MissingRequestHeaderException ex) {
        return buildProblem(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR",
                "Missing Required Header",
                "Required header '" + ex.getHeaderName() + "' is missing"
        );
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ProblemDetail handleMissingParam(MissingServletRequestParameterException ex) {
        return buildProblem(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR",
                "Missing Required Parameter",
                "Required query parameter '" + ex.getParameterName() + "' is missing"
        );
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleParamTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return buildProblem(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR",
                "Invalid Parameter Value",
                "Parameter '" + ex.getName() + "' has an invalid value"
        );
    }

    @ExceptionHandler(InboxItemNotFoundException.class)
    public ProblemDetail handleInboxNotFound(InboxItemNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, ex.getCode(), "Inbox Item Not Found", ex.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unhandled exception in notification-service", ex);
        return buildProblem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "NOTIFICATION_INTERNAL_ERROR",
                "Internal Notification Error",
                "An unexpected error occurred while processing the notification request"
        );
    }

    private ProblemDetail buildProblem(HttpStatus status, String code, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(PROBLEM_BASE_URI + code.toLowerCase().replace('_', '-')));
        problem.setTitle(title);
        problem.setProperty("code", code);
        String traceId = MDC.get(TraceContextFilter.MDC_TRACE_ID);
        if (traceId != null && !traceId.isBlank()) {
            problem.setProperty("traceId", traceId);
        }
        return problem;
    }
}
