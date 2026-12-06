package io.finflow.payment.api;

import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.AccountLockContentionException;
import io.finflow.payment.domain.ApprovalAlreadyDecidedException;
import io.finflow.payment.domain.ApprovalLockContentionException;
import io.finflow.payment.domain.ApprovalMakerMismatchException;
import io.finflow.payment.domain.ApprovalNotFoundException;
import io.finflow.payment.domain.ApprovalRequiredException;
import io.finflow.payment.domain.ApprovalThresholdNotMetException;
import io.finflow.payment.domain.CoreTimeoutException;
import io.finflow.payment.domain.CoreUnavailableException;
import io.finflow.payment.domain.IdempotencyInProgressException;
import io.finflow.payment.domain.IdempotencyKeyReusedException;
import io.finflow.payment.domain.IllegalStateTransitionException;
import io.finflow.payment.domain.InvalidApprovalStateException;
import io.finflow.payment.domain.InvalidReconExceptionStateException;
import io.finflow.payment.domain.InvalidTransferStateException;
import io.finflow.payment.domain.MakerCheckerSameUserException;
import io.finflow.payment.domain.PaymentValidationException;
import io.finflow.payment.domain.ReconExceptionNotFoundException;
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
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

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

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleParamTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return buildProblem(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR",
                "Invalid Parameter Value",
                "Parameter '" + ex.getName() + "' has an invalid value"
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

    @ExceptionHandler(ApprovalRequiredException.class)
    public ProblemDetail handleApprovalRequired(ApprovalRequiredException ex) {
        ProblemDetail problem = buildProblem(
                HttpStatus.UNPROCESSABLE_CONTENT,
                ex.getCode(),
                "Maker-Checker Approval Required",
                ex.getMessage()
        );
        problem.setProperty("thresholdVnd", ex.getThresholdVnd());
        return problem;
    }

    @ExceptionHandler(ApprovalThresholdNotMetException.class)
    public ProblemDetail handleApprovalThresholdNotMet(ApprovalThresholdNotMetException ex) {
        ProblemDetail problem = buildProblem(
                HttpStatus.UNPROCESSABLE_CONTENT,
                ex.getCode(),
                "Approval Threshold Not Met",
                ex.getMessage()
        );
        problem.setProperty("thresholdVnd", ex.getThresholdVnd());
        return problem;
    }

    @ExceptionHandler(ApprovalNotFoundException.class)
    public ProblemDetail handleApprovalNotFound(ApprovalNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, ex.getCode(), "Transfer Approval Not Found", ex.getMessage());
    }

    @ExceptionHandler(MakerCheckerSameUserException.class)
    public ProblemDetail handleMakerCheckerSameUser(MakerCheckerSameUserException ex) {
        return buildProblem(HttpStatus.FORBIDDEN, ex.getCode(), "Maker Cannot Approve Own Request", ex.getMessage());
    }

    @ExceptionHandler(ApprovalMakerMismatchException.class)
    public ProblemDetail handleApprovalMakerMismatch(ApprovalMakerMismatchException ex) {
        return buildProblem(HttpStatus.FORBIDDEN, ex.getCode(), "Approval Maker Mismatch", ex.getMessage());
    }

    @ExceptionHandler(ApprovalLockContentionException.class)
    public ResponseEntity<ProblemDetail> handleApprovalLockContention(ApprovalLockContentionException ex) {
        ProblemDetail problem = buildProblem(
                HttpStatus.CONFLICT,
                ex.getCode(),
                "Approval Lock Contention",
                ex.getMessage()
        );
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(problem);
    }

    @ExceptionHandler(ApprovalAlreadyDecidedException.class)
    public ProblemDetail handleApprovalAlreadyDecided(ApprovalAlreadyDecidedException ex) {
        return buildProblem(HttpStatus.CONFLICT, ex.getCode(), "Approval Already Decided", ex.getMessage());
    }

    @ExceptionHandler(InvalidApprovalStateException.class)
    public ProblemDetail handleInvalidApprovalState(InvalidApprovalStateException ex) {
        return buildProblem(HttpStatus.CONFLICT, ex.getCode(), "Invalid Approval State", ex.getMessage());
    }

    @ExceptionHandler(IllegalStateTransitionException.class)
    public ProblemDetail handleIllegalTransition(IllegalStateTransitionException ex) {
        log.error("Illegal state transition: {}", ex.getMessage());
        return buildProblem(HttpStatus.CONFLICT, ex.getCode(), "Illegal Transfer State Transition", ex.getMessage());
    }

    @ExceptionHandler(ReconExceptionNotFoundException.class)
    public ProblemDetail handleReconExceptionNotFound(ReconExceptionNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, ex.getCode(), "Reconciliation Exception Not Found", ex.getMessage());
    }

    @ExceptionHandler(InvalidReconExceptionStateException.class)
    public ProblemDetail handleInvalidReconExceptionState(InvalidReconExceptionStateException ex) {
        return buildProblem(HttpStatus.CONFLICT, ex.getCode(), "Invalid Reconciliation Exception State", ex.getMessage());
    }

    @ExceptionHandler({CoreUnavailableException.class, CoreTimeoutException.class})
    public ProblemDetail handleCoreUnavailable(RuntimeException ex) {
        return buildProblem(
                HttpStatus.SERVICE_UNAVAILABLE,
                "CORE_UNAVAILABLE",
                "Core Banking Unavailable",
                ex.getMessage()
        );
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
