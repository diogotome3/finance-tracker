package com.financetracker.transaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.validation.beanvalidation.SpringConstraintValidatorFactory;

import com.financetracker.common.domain.TransactionType;

/**
 * Each validation rule on {@link TransactionRequest}, tested at its boundaries: one valid request with every field
 * at its lowest accepted value, one with every field at its highest, and one invalid request per rule.
 *
 * {@code @ReasonableDate}'s validator needs the Clock, so a plain {@code Validation.buildDefaultValidatorFactory()}
 * can't create it. Like DateConstraintsWiringTest, the validator gets a fixed Clock from Spring, but from a bare
 * bean factory instead of a whole application context: "today" is always 2026-06-15, so the last valid date is
 * 2027-06-15.
 */
class TransactionRequestValidationTest {

    private static final Clock TODAY_2026_06_15 = Clock.fixed(Instant.parse("2026-06-15T12:00:00Z"), ZoneOffset.UTC);

    private static final LocalValidatorFactoryBean validator = validatorWith(TODAY_2026_06_15);

    private static LocalValidatorFactoryBean validatorWith(Clock clock) {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        beans.registerSingleton("clock", clock);
        LocalValidatorFactoryBean factory = new LocalValidatorFactoryBean();
        // The same factory Spring Boot uses: it builds each ConstraintValidator as a bean, injecting the Clock.
        factory.setConstraintValidatorFactory(new SpringConstraintValidatorFactory(beans));
        factory.afterPropertiesSet();
        return factory;
    }

    @AfterAll
    static void closeFactory() {
        validator.close();
    }

    private static final String DESCRIPTION = "Weekly groceries";
    private static final BigDecimal AMOUNT = new BigDecimal("54.30");
    private static final TransactionType TYPE = TransactionType.EXPENSE;
    private static final Long CATEGORY_ID = 3L;
    private static final LocalDate DATE = LocalDate.of(2026, 6, 1);

    private static TransactionRequest withDescription(String description) {
        return new TransactionRequest(description, AMOUNT, TYPE, CATEGORY_ID, DATE, null);
    }

    private static TransactionRequest withAmount(String amount) {
        return new TransactionRequest(DESCRIPTION, amount == null ? null : new BigDecimal(amount), TYPE, CATEGORY_ID,
                DATE, null);
    }

    private static TransactionRequest withDate(String isoDate) {
        return new TransactionRequest(DESCRIPTION, AMOUNT, TYPE, CATEGORY_ID,
                isoDate == null ? null : LocalDate.parse(isoDate), null);
    }

    private static TransactionRequest withNotes(String notes) {
        return new TransactionRequest(DESCRIPTION, AMOUNT, TYPE, CATEGORY_ID, DATE, notes);
    }

    @Test
    void everyFieldAtItsLowerBound_isValid() {
        TransactionRequest request = new TransactionRequest(
                "d", new BigDecimal("0.01"), TYPE, CATEGORY_ID, LocalDate.of(2000, 1, 1), null);

        assertThat(validator.validate(request)).isEmpty();
    }

    @Test
    void everyFieldAtItsUpperBound_isValid() {
        TransactionRequest request = new TransactionRequest(
                "d".repeat(255), new BigDecimal("9999999999.99"), TYPE, CATEGORY_ID, LocalDate.of(2027, 6, 15),
                "n".repeat(1000));

        assertThat(validator.validate(request)).isEmpty();
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                arguments(named("blank description", withDescription("   ")), "description"),
                arguments(named("description of 256 chars", withDescription("d".repeat(256))), "description"),
                arguments(named("missing amount", withAmount(null)), "amount"),
                arguments(named("amount 0", withAmount("0")), "amount"),
                arguments(named("amount 12.345 (not rounded)", withAmount("12.345")), "amount"),
                arguments(named("amount 10000000000.00", withAmount("10000000000.00")), "amount"),
                arguments(named("missing type",
                        new TransactionRequest(DESCRIPTION, AMOUNT, null, CATEGORY_ID, DATE, null)), "type"),
                arguments(named("missing category",
                        new TransactionRequest(DESCRIPTION, AMOUNT, TYPE, null, DATE, null)), "categoryId"),
                arguments(named("missing date", withDate(null)), "transactionDate"),
                arguments(named("date 1999-12-31", withDate("1999-12-31")), "transactionDate"),
                arguments(named("date one day past today + 1 year", withDate("2027-06-16")), "transactionDate"),
                arguments(named("notes of 1001 chars", withNotes("n".repeat(1001))), "notes")
        );
    }

    @ParameterizedTest(name = "{0} -> rejected on {1}")
    @MethodSource("invalidRequests")
    void invalidRequest_isRejectedOnItsField(TransactionRequest request, String field) {
        assertThat(validator.validate(request))
                .singleElement()
                .satisfies(v -> assertThat(v.getPropertyPath()).hasToString(field));
    }
}
