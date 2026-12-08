package com.financetracker.transaction;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.financetracker.common.domain.TransactionType;
import com.financetracker.common.validation.ReasonableDate;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** The body of both create (POST) and update (PUT): an update replaces every field. */
public record TransactionRequest (
    @NotBlank @Size(max = 255) String description,
    @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal amount,   // NUMERIC(12, 2)
    @NotNull TransactionType type,
    @NotNull Long categoryId,
    @NotNull @ReasonableDate LocalDate transactionDate,
    @Size(max = 1000) String notes
) {
    public TransactionRequest {
        if (description != null) {
            description = description.strip();
        }
        if (amount != null) {
            amount = toCents(amount);
        }
        if (notes != null) {
            notes = notes.strip();
            if (notes.isBlank()) {
                notes = null;
            }
        }
    }

    /**
     * 54.3 becomes 54.30, the scale PostgreSQL stores, so a response built from the saved entity shows the same
     * value a later read would. Only when that is exact: 12.345 is left as it is, for @Digits to reject. Rounding
     * it would silently change the user's amount.
     */
    private static BigDecimal toCents(BigDecimal amount) {
        // stripTrailingZeros first, so 12.340 (3 decimals, but an exact 12.34) is accepted too.
        return amount.stripTrailingZeros().scale() <= 2 ? amount.setScale(2) : amount;
    }
}
