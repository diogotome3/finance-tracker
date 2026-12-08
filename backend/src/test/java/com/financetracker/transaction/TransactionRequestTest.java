package com.financetracker.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.financetracker.common.domain.TransactionType;

/**
 * The normalisation in {@link TransactionRequest}'s constructor. That 12.345 is not rounded is proven by
 * TransactionRequestValidationTest, which still rejects it.
 */
class TransactionRequestTest {

    private static TransactionRequest request(String description, String amount, String notes) {
        return new TransactionRequest(description, new BigDecimal(amount), TransactionType.EXPENSE, 3L,
                LocalDate.of(2026, 6, 1), notes);
    }

    @Test
    void descriptionAndNotes_areTrimmed() {
        TransactionRequest request = request("  Weekly groceries  ", "1.00", "  Paid by card  ");

        assertThat(request.description()).isEqualTo("Weekly groceries");
        assertThat(request.notes()).isEqualTo("Paid by card");
    }

    @Test
    void blankNotes_becomeNull() {
        assertThat(request("Weekly groceries", "1.00", "   ").notes()).isNull();
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "54.3,   54.30",
            "12.340, 12.34",   // 3 decimals, but an exact number of cents
    })
    void amount_isSetToScale2(String amount, String expected) {
        // isEqualTo, not isEqualByComparingTo: BigDecimal.equals also compares the scale, which is what's tested.
        assertThat(request("Weekly groceries", amount, null).amount()).isEqualTo(new BigDecimal(expected));
    }
}
