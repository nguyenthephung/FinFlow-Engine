package io.finflow.payment.api;

import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.AccountLockContentionException;
import io.finflow.payment.domain.IdempotencyInProgressException;
import io.finflow.payment.domain.IdempotencyKeyReusedException;
import io.finflow.payment.domain.IllegalStateTransitionException;
import io.finflow.payment.domain.InvalidTransferStateException;
import io.finflow.payment.domain.PaymentValidationException;
import io.finflow.payment.domain.TransferNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String PROBLEM_BASE_URI = "https://finflow.io/problems/";

    @ExceptionHandler(PaymentValidationException.class)
    public ProblemDetail handleValidation(PaymentValidationException ex) {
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

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadableBody(HttpMessageNotReadableException ex) {
        return buildProblem(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR",
                "Malformed Request Body",
                "Request body could not be parsed"
        );
    }

    @ExceptionHandler(IdempotencyInProgressException.class)
    public ResponseEntity<ProblemDetail> handleIdempotencyInProgress(IdempotencyInProgressException ex) {
        ProblemDetail problem = buildProblem(
                HttpStatus.CONFLICT,
                ex.getCode(),
                "Transfer Already In Progress",
                ex.getMessage()
        );
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .header(HttpHeaders.RETRY_AFTER, "2")
                .body(problem);
    }

    @ExceptionHandler(AccountLockContentionException.class)
    public ResponseEntity<ProblemDetail> handleLockContention(AccountLockContentionException ex) {
        ProblemDetail problem = buildProblem(
                HttpStatus.CONFLICT,
                ex.getCode(),
                "Account Lock Contention",
                ex.getMessage()
        );
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(problem);
    }

    @ExceptionHandler(IdempotencyKeyReusedException.class)
    public ProblemDetail handleIdempotencyReused(IdempotencyKeyReusedException ex) {
        return buildProblem(
                HttpStatus.UNPROCESSABLE_CONTENT,
                ex.getCode(),
                "Idempotency Key Reused With Different Payload",
                ex.getMessage()
        );
    }

    @ExceptionHandler(TransferNotFoundException.class)
    public ProblemDetail handleTransferNotFound(TransferNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, ex.getCode(), "Transfer Not Found", ex.getMessage());
    }

    @ExceptionHandler(InvalidTransferStateException.class)
    public ProblemDetail handleInvalidTransferState(InvalidTransferStateException ex) {
        return buildProblem(HttpStatus.CONFLICT, ex.getCode(), "Invalid Transfer State", ex.getMessage());
    }

    @ExceptionHandler(IllegalStateTransitionException.class)
    public ProblemDetail handleIllegalTransition(IllegalStateTransitionException ex) {
        log.error("Illegal state transition: {}", ex.getMessage());
        return buildProblem(HttpStatus.CONFLICT, ex.getCode(), "Illegal Transfer State Transition", ex.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unhandled exception in payment-service", ex);
        return buildProblem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "PAYMENT_INTERNAL_ERROR",
                "Internal Payment Error",
                "An unexpected error occurred while processing the transfer"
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
