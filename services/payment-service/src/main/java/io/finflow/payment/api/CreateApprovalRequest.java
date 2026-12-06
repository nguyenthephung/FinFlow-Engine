package io.finflow.payment.api;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record CreateApprovalRequest(
        @NotBlank(message = "fromAccount is required")
        @Pattern(regexp = "^[A-Za-z0-9]{6,32}$", message = "fromAccount must be 6-32 alphanumeric characters")
        String fromAccount,

        @NotBlank(message = "toAccount is required")
        @Pattern(regexp = "^[A-Za-z0-9]{6,32}$", message = "toAccount must be 6-32 alphanumeric characters")
        String toAccount,

        @NotNull(message = "amount is required")
        @DecimalMin(value = "0.01", message = "amount must be greater than 0")
        @Digits(integer = 17, fraction = 2, message = "amount must have at most 17 integer digits and 2 fraction digits")
        BigDecimal amount,

        @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter ISO code")
        String currency,

        @Size(max = 255, message = "description must be at most 255 characters")
        String description,

        Boolean submitImmediately
) {
    public String resolvedCurrency() {
        return (currency == null || currency.isBlank()) ? "VND" : currency.trim().toUpperCase();
    }

    public boolean isSubmitImmediately() {
        return Boolean.TRUE.equals(submitImmediately);
    }
}
