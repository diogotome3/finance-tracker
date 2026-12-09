package com.financetracker.transaction;

import static com.financetracker.common.domain.TransactionType.EXPENSE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.financetracker.category.CategorySummary;
import com.financetracker.common.config.AppProperties;
import com.financetracker.common.exception.BusinessRuleException;
import com.financetracker.common.exception.ResourceNotFoundException;
import com.financetracker.common.security.SecurityConfig;
import com.financetracker.common.web.PageResponse;

/**
 * The HTTP contract of {@link TransactionController}: binding, validation, status codes and the error format
 *
 * A web slice like CategoryControllerTest, plus a fixed Clock: {@code @ReasonableDate}'s validator needs a Clock
 * bean, and ClockConfig is a {@code @Configuration} the slice doesn't load. Fixed, so "today" doesn't depend on the
 * day the tests run. The business rules behind each 404/422 are tested in {@link TransactionServiceTest}
 */
@WebMvcTest(TransactionController.class)
@Import({SecurityConfig.class, TransactionControllerTest.FixedClockConfig.class})
@EnableConfigurationProperties(AppProperties.class)
class TransactionControllerTest {

    private static final String BASE = "/api/transactions";
    private static final Instant NOW = Instant.parse("2026-11-25T10:15:30Z");

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private TransactionService transactionService;

    private static TransactionResponse response(long id, String description, String amount) {
        return new TransactionResponse(id, description, new BigDecimal(amount), EXPENSE,
                new CategorySummary(3L, "Food", "#8B5CF6"), LocalDate.of(2026, 11, 3), null, NOW, NOW);
    }

    /** A valid body; tests replace one value to make it invalid */
    private static String body(String amount, String description, String type, String date) {
        return """
                {"description": %s, "amount": %s, "type": %s, "categoryId": 3, "transactionDate": %s}
                """.formatted(description, amount, type, date);
    }

    private static String validBody() {
        return body("12.50", "\"Groceries\"", "\"EXPENSE\"", "\"2026-11-03\"");
    }

    @Nested
    class List_ {

        @Test
        void withoutParams_usesPage0Size20_andReturnsThePage() {
            when(transactionService.list(PageRequest.of(0, 20))).thenReturn(
                    new PageResponse<>(List.of(response(2L, "Rent", "800.00"), response(1L, "Groceries", "12.50")),
                            0, 20, 2, 1));

            MvcTestResult result = mvc.get().uri(BASE).exchange();

            assertThat(result).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
            assertThat(result).bodyJson().extractingPath("$.content[*].id").asArray().containsExactly(2, 1);
            assertThat(result).bodyJson().extractingPath("$.page").isEqualTo(0);
            assertThat(result).bodyJson().extractingPath("$.size").isEqualTo(20);
            assertThat(result).bodyJson().extractingPath("$.totalElements").isEqualTo(2);
            assertThat(result).bodyJson().extractingPath("$.totalPages").isEqualTo(1);
        }

        @Test
        void withPageAndSize_passesThemToTheService() {
            when(transactionService.list(any())).thenReturn(new PageResponse<>(List.of(), 2, 100, 0, 0));

            assertThat(mvc.get().uri(BASE).param("page", "2").param("size", "100")).hasStatusOk();
            verify(transactionService).list(PageRequest.of(2, 100));
        }

        @Test
        void negativePage_is400_andNeverCallsTheService() {
            assertValidationError(mvc.get().uri(BASE).param("page", "-1").exchange(), "page");
            verifyNoInteractions(transactionService);
        }

        @ParameterizedTest
        @ValueSource(strings = {"0", "101"})
        void sizeOutOf1To100_is400_andNeverCallsTheService(String size) {
            assertValidationError(mvc.get().uri(BASE).param("size", size).exchange(), "size");
            verifyNoInteractions(transactionService);
        }
    }

    @Nested
    class Get {

        @Test
        void found_returns200WithTheTransaction() {
            when(transactionService.get(42L)).thenReturn(response(42L, "Groceries", "12.50"));

            MvcTestResult result = mvc.get().uri(BASE + "/42").exchange();

            assertThat(result).hasStatusOk();
            assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(42);
            // Plain decimal with both cents (checked on the raw text: JSON path would read it as the double 12.5)
            assertThat(result).bodyText().contains("\"amount\":12.50");
            assertThat(result).bodyJson().extractingPath("$.transactionDate").isEqualTo("2026-11-03");
            assertThat(result).bodyJson().extractingPath("$.category.name").isEqualTo("Food");
        }

        @Test
        void notFound_is404ProblemDetails() {
            when(transactionService.get(42L)).thenThrow(new ResourceNotFoundException("Transaction 42 not found"));

            assertProblem(mvc.get().uri(BASE + "/42").exchange(), HttpStatus.NOT_FOUND, "Transaction 42 not found");
        }
    }

    @Nested
    class Create {

        @Test
        void valid_returns201WithLocationAndBody() {
            when(transactionService.create(any())).thenReturn(response(42L, "Groceries", "12.50"));

            MvcTestResult result = postJson(validBody()).exchange();

            assertThat(result)
                    .hasStatus(HttpStatus.CREATED)
                    .hasHeader(HttpHeaders.LOCATION, "http://localhost/api/transactions/42");
            assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(42);
            assertThat(result).bodyJson().extractingPath("$.description").isEqualTo("Groceries");
        }

        @Test
        void passesTheBoundRequestToTheService() {
            when(transactionService.create(any())).thenReturn(response(42L, "Groceries", "12.50"));

            postJson(body("12.5", "\"  Groceries  \"", "\"EXPENSE\"", "\"2026-11-03\"")).exchange();

            // The record's compact constructor strips the description and scales the amount to cents
            verify(transactionService).create(new TransactionRequest(
                    "Groceries", new BigDecimal("12.50"), EXPENSE, 3L, LocalDate.of(2026, 11, 3), null));
        }

        @ParameterizedTest
        @ValueSource(strings = {"0", "-5", "12.345"})
        void amountNotPositiveOrWithMoreThan2Decimals_is400WithAFieldError(String amount) {
            assertValidationError(postJson(body(amount, "\"Groceries\"", "\"EXPENSE\"", "\"2026-11-03\""))
                    .exchange(), "amount");
            verifyNoInteractions(transactionService);
        }

        @Test
        void missingAmount_is400WithAFieldError() {
            assertValidationError(postJson("""
                    {"description": "Groceries", "type": "EXPENSE", "categoryId": 3, "transactionDate": "2026-11-03"}
                    """).exchange(), "amount");
            verifyNoInteractions(transactionService);
        }

        @Test
        void blankDescription_is400WithAFieldError() {
            assertValidationError(postJson(body("12.50", "\"   \"", "\"EXPENSE\"", "\"2026-11-03\""))
                    .exchange(), "description");
            verifyNoInteractions(transactionService);
        }

        @Test
        void unreasonableDate_is400WithAFieldError() {
            // The fixed Clock's today is 2026-11-25, so one year later is the last date allowed
            assertValidationError(postJson(body("12.50", "\"Groceries\"", "\"EXPENSE\"", "\"2027-11-26\""))
                    .exchange(), "transactionDate");
            verifyNoInteractions(transactionService);
        }

        // The next three fail earlier than validation: Jackson can't build the request at all

        @Test
        void nonNumericAmount_is400MalformedBody() {
            assertMalformed(postJson(body("\"abc\"", "\"Groceries\"", "\"EXPENSE\"", "\"2026-11-03\""))
                    .exchange(), "amount");
        }

        @Test
        void unknownType_is400MalformedBody() {
            assertMalformed(postJson(body("12.50", "\"Groceries\"", "\"FOO\"", "\"2026-11-03\""))
                    .exchange(), "type");
        }

        @Test
        void impossibleDate_is400MalformedBody() {
            assertMalformed(postJson(body("12.50", "\"Groceries\"", "\"EXPENSE\"", "\"2026-02-30\""))
                    .exchange(), "transactionDate");
        }

        @Test
        void unusableCategory_is422ProblemDetails() {
            when(transactionService.create(any()))
                    .thenThrow(new BusinessRuleException("Category 3 does not exist"));

            assertProblem(postJson(validBody()).exchange(),
                    HttpStatus.UNPROCESSABLE_CONTENT, "Category 3 does not exist");
        }
    }

    @Nested
    class Update {

        @Test
        void valid_returns200WithTheUpdatedTransaction() {
            when(transactionService.update(eq(5L), any())).thenReturn(response(5L, "Groceries", "12.50"));

            MvcTestResult result = putJson(5L, validBody()).exchange();

            assertThat(result).hasStatusOk();
            assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(5);
            verify(transactionService).update(5L, new TransactionRequest(
                    "Groceries", new BigDecimal("12.50"), EXPENSE, 3L, LocalDate.of(2026, 11, 3), null));
        }

        @Test
        void invalidBody_is400_andNeverCallsTheService() {
            assertValidationError(putJson(5L, body("0", "\"Groceries\"", "\"EXPENSE\"", "\"2026-11-03\""))
                    .exchange(), "amount");
            verifyNoInteractions(transactionService);
        }

        @Test
        void notFound_is404ProblemDetails() {
            when(transactionService.update(eq(5L), any()))
                    .thenThrow(new ResourceNotFoundException("Transaction 5 not found"));

            assertProblem(putJson(5L, validBody()).exchange(), HttpStatus.NOT_FOUND, "Transaction 5 not found");
        }

        @Test
        void categoryOfTheOtherType_is422ProblemDetails() {
            when(transactionService.update(eq(5L), any()))
                    .thenThrow(new BusinessRuleException("Category 'Salary' is for income transactions, not expense"));

            assertProblem(putJson(5L, validBody()).exchange(), HttpStatus.UNPROCESSABLE_CONTENT,
                    "Category 'Salary' is for income transactions, not expense");
        }
    }

    @Nested
    class Delete {

        @Test
        void found_returns204WithNoBody() {
            MvcTestResult result = mvc.delete().uri(BASE + "/5").exchange();

            assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
            assertThat(result.getResponse().getContentLength()).isZero();
            verify(transactionService).delete(5L);
        }

        @Test
        void notFound_is404ProblemDetails() {
            doThrow(new ResourceNotFoundException("Transaction 5 not found")).when(transactionService).delete(5L);

            assertProblem(mvc.delete().uri(BASE + "/5").exchange(), HttpStatus.NOT_FOUND, "Transaction 5 not found");
        }
    }

    // --- helpers ---

    private MockMvcRequestBuilder postJson(String json) {
        return mvc.post().uri(BASE).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private MockMvcRequestBuilder putJson(long id, String json) {
        return mvc.put().uri(BASE + "/" + id).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    /** A Bean Validation failure: 400 Problem Details whose errors list names the field */
    private static void assertValidationError(MvcTestResult result, String field) {
        assertProblem(result, HttpStatus.BAD_REQUEST, "Request validation failed.");
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray().contains(field);
    }

    /** A body Jackson couldn't read: 400 Problem Details naming the field, and the service is never called */
    private void assertMalformed(MvcTestResult result, String field) {
        assertProblem(result, HttpStatus.BAD_REQUEST, "Malformed request body.");
        assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo(field);
        assertThat(result).bodyJson().extractingPath("$.errors[0].message").isEqualTo("has an invalid value");
        verifyNoInteractions(transactionService);
    }

    /** The RFC 9457 shape every error response has; GlobalExceptionHandlerIT covers the rest of the format */
    private static void assertProblem(MvcTestResult result, HttpStatus status, String detail) {
        assertThat(result).hasStatus(status).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(status.value());
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo(detail);
    }
}
