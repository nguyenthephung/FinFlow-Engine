package io.finflow.payment.api;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record CreateTransferRequest(
        @NotBlank(message = "fromAccount is required")
        @Size(min = 6, max = 32, message = "fromAccount length must be between 6 and 32")
        @Pattern(regexp = "^[A-Za-z0-9]+$", message = "fromAccount must be alphanumeric")
        String fromAccount,

        @NotBlank(message = "toAccount is required")
        @Size(min = 6, max = 32, message = "toAccount length must be between 6 and 32")
        @Pattern(regexp = "^[A-Za-z0-9]+$", message = "toAccount must be alphanumeric")
        String toAccount,

        @NotNull(message = "amount is required")
        @DecimalMin(value = "0.01", message = "amount must be greater than 0")
        @Digits(integer = 17, fraction = 2, message = "amount must have at most 17 integer digits and 2 decimal places")
        BigDecimal amount,

        @Pattern(regexp = "VND", message = "currency must be VND")
        String currency,

        @Size(max = 255, message = "description must be at most 255 characters")
        String description
) {
    public String resolvedCurrency() {
        return (currency == null || currency.isBlank()) ? "VND" : currency;
    }
}
