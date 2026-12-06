package io.finflow.core.api;

import io.finflow.core.config.TraceContextFilter;
import io.finflow.core.domain.CoreAccountInactiveException;
import io.finflow.core.domain.CoreAccountNotFoundException;
import io.finflow.core.domain.CoreExternalRefConflictException;
import io.finflow.core.domain.CoreInsufficientFundsException;
import io.finflow.core.domain.CoreSystemUnavailableException;
import io.finflow.core.domain.CoreTransactionNotFoundException;
import io.finflow.core.domain.CoreValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.net.URI;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String PROBLEM_BASE_URI = "https://finflow.io/problems/";

    @ExceptionHandler(CoreValidationException.class)
    public ProblemDetail handleValidation(CoreValidationException ex) {
        return buildProblem(HttpStatus.BAD_REQUEST, ex.getCode(), "Validation Error", ex.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleMethodArgumentNotValid(MethodArgumentNotValidException ex) {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return buildProblem(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Validation Error", detail);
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
                "Query parameter '" + ex.getName() + "' has an invalid value"
        );
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadableBody(HttpMessageNotReadableException ex) {
        return buildProblem(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR",
                "Malformed Request Body",
                "Request body could not be parsed or contains invalid enum/number values"
        );
    }

    @ExceptionHandler(CoreAccountNotFoundException.class)
    public ProblemDetail handleAccountNotFound(CoreAccountNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, ex.getCode(), "Core Account Not Found", ex.getMessage());
    }

    @ExceptionHandler(CoreTransactionNotFoundException.class)
    public ProblemDetail handleTxnNotFound(CoreTransactionNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, ex.getCode(), "Core Transaction Not Found", ex.getMessage());
    }

    @ExceptionHandler(CoreInsufficientFundsException.class)
    public ProblemDetail handleInsufficientFunds(CoreInsufficientFundsException ex) {
        return buildProblem(HttpStatus.UNPROCESSABLE_CONTENT, ex.getCode(), "Insufficient Funds", ex.getMessage());
    }

    @ExceptionHandler(CoreAccountInactiveException.class)
    public ProblemDetail handleAccountInactive(CoreAccountInactiveException ex) {
        return buildProblem(HttpStatus.UNPROCESSABLE_CONTENT, ex.getCode(), "Core Account Inactive", ex.getMessage());
    }

    @ExceptionHandler(CoreExternalRefConflictException.class)
    public ProblemDetail handleExternalRefConflict(CoreExternalRefConflictException ex) {
        return buildProblem(HttpStatus.UNPROCESSABLE_CONTENT, ex.getCode(), "External Reference Conflict", ex.getMessage());
    }

    @ExceptionHandler(CoreSystemUnavailableException.class)
    public ProblemDetail handleSystemUnavailable(CoreSystemUnavailableException ex) {
        return buildProblem(HttpStatus.SERVICE_UNAVAILABLE, ex.getCode(), "Core System Unavailable", ex.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unhandled exception in mock-core-esb", ex);
        return buildProblem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "CORE_INTERNAL_ERROR",
                "Internal Core Banking Error",
                "An unexpected error occurred while processing the core banking request"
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
