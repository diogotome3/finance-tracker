package com.financetracker.transaction;

import static com.financetracker.support.TestData.aCategory;
import static com.financetracker.support.TestData.anExpense;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.financetracker.category.Category;
import com.financetracker.category.CategorySummary;
import com.financetracker.common.domain.TransactionType;

/** Plain unit tests: the mapper has no dependencies, so no Spring context is needed. */
class TransactionMapperTest {

    private final TransactionMapper mapper = new TransactionMapper();

    /** id is set by JPA, so BaseEntity has no setter; fill it in as a saved category would have. */
    private static Category savedCategory(long id, String name, TransactionType type, String color) {
        Category category = aCategory().ownedBy(7L).withName(name).withType(type).withColor(color).build();
        ReflectionTestUtils.setField(category, "id", id);
        return category;
    }

    private static final TransactionRequest SALARY_REQUEST = new TransactionRequest(
            "November pay", new BigDecimal("2500.00"), TransactionType.INCOME, 1L, LocalDate.of(2026, 6, 1),
            "Bonus included");

    @Test
    void toResponse_copiesEveryField_andNestsACategorySummary() {
        Category groceries = savedCategory(3L, "Groceries", TransactionType.EXPENSE, "#8B5CF6");
        Transaction transaction = anExpense()
                .in(groceries)
                .describedAs("Weekly groceries")
                .amount("54.30")
                .on("2026-06-01")
                .withNotes("Paid by card")
                .build();
        // id and timestamps are set by JPA; fill them in as a saved entity would have.
        Instant created = Instant.parse("2026-06-01T10:00:00Z");
        Instant updated = Instant.parse("2026-06-02T10:00:00Z");
        ReflectionTestUtils.setField(transaction, "id", 42L);
        ReflectionTestUtils.setField(transaction, "createdAt", created);
        ReflectionTestUtils.setField(transaction, "updatedAt", updated);

        TransactionResponse response = mapper.toResponse(transaction);

        assertThat(response)
                .usingRecursiveComparison()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(new TransactionResponse(
                        42L, "Weekly groceries", new BigDecimal("54.30"), TransactionType.EXPENSE,
                        new CategorySummary(3L, "Groceries", "#8B5CF6"),
                        LocalDate.of(2026, 6, 1), "Paid by card", created, updated));
    }

    @Test
    void toEntity_copiesEveryRequestField_andSetsTheGivenCategoryAndOwner() {
        Category salary = savedCategory(1L, "Salary", TransactionType.INCOME, null);

        Transaction transaction = mapper.toEntity(SALARY_REQUEST, salary, 7L);

        assertThat(transaction.getUserId()).isEqualTo(7L);
        assertThat(transaction.getCategory()).isSameAs(salary);
        assertRequestFieldsCopied(transaction);
    }

    @Test
    void updateEntity_overwritesEveryEditableField_includingCategoryAndType() {
        Category groceries = savedCategory(3L, "Groceries", TransactionType.EXPENSE, null);
        Category salary = savedCategory(1L, "Salary", TransactionType.INCOME, null);
        Transaction transaction = anExpense()
                .in(groceries)
                .describedAs("Old description")
                .amount("10.00")
                .on("2026-01-15")
                .withNotes("Old notes")
                .build();

        mapper.updateEntity(transaction, SALARY_REQUEST, salary);

        assertThat(transaction.getCategory()).isSameAs(salary);
        assertRequestFieldsCopied(transaction);
    }

    private static void assertRequestFieldsCopied(Transaction transaction) {
        assertThat(transaction.getType()).isEqualTo(TransactionType.INCOME);
        assertThat(transaction.getDescription()).isEqualTo("November pay");
        assertThat(transaction.getAmount()).isEqualByComparingTo("2500.00");
        assertThat(transaction.getTransactionDate()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(transaction.getNotes()).isEqualTo("Bonus included");
    }
}
