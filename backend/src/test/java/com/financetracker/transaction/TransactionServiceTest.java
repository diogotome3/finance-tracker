package com.financetracker.transaction;

import static com.financetracker.common.domain.TransactionType.EXPENSE;
import static com.financetracker.common.domain.TransactionType.INCOME;
import static com.financetracker.support.TestData.aCategory;
import static com.financetracker.support.TestData.anExpense;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;

import com.financetracker.category.Category;
import com.financetracker.category.CategoryRepository;
import com.financetracker.common.domain.TransactionType;
import com.financetracker.common.exception.BusinessRuleException;
import com.financetracker.common.exception.ResourceNotFoundException;
import com.financetracker.common.security.CurrentUserProvider;
import com.financetracker.common.web.PageResponse;

/**
 * Business rules of {@link TransactionService}, with the repositories and current user mocked
 *
 * The mapper is the real one: it is a pure function, and mocking it would only add stubbing. Called directly
 * like this, the service has no Spring proxy, so {@code @Transactional} is not exercised here. The queries
 * themselves (ownership filter, order, category fetched in the same SELECT) are proven against PostgreSQL in
 * {@link TransactionRepositoryIT} and CategoryRepositoryIT
 */
@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    private static final long USER_ID = 7L;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private CurrentUserProvider currentUserProvider;

    private TransactionService service;

    @BeforeEach
    void setUp() {
        service = new TransactionService(transactionRepository, categoryRepository, new TransactionMapper(),
                currentUserProvider);
        // Every service method asks for the current user, so this stub is used by every test (strict stubs)
        when(currentUserProvider.currentUserId()).thenReturn(USER_ID);
    }

    /** A category as a saved entity would look: with an id */
    private static Category savedCategory(long id, String name, TransactionType type) {
        Category category = aCategory().ownedBy(USER_ID).withName(name).withType(type).build();
        ReflectionTestUtils.setField(category, "id", id);
        return category;
    }

    /** A saved transaction: with an id, in a saved category */
    private static Transaction savedTransaction(long id) {
        Transaction transaction = anExpense().in(savedCategory(3L, "Food", EXPENSE)).build();
        ReflectionTestUtils.setField(transaction, "id", id);
        return transaction;
    }

    @Nested
    class List_ {

        @Test
        void asksForTheCurrentUsersTransactionsNewestFirst_andMapsThePage() {
            when(transactionRepository.findAllByUserId(eq(USER_ID), any(Pageable.class))).thenAnswer(inv ->
                    new PageImpl<>(List.of(savedTransaction(42L)), inv.getArgument(1), 21));

            // The client's sort is ignored: custom sorting comes in Phase 6
            PageResponse<TransactionResponse> result = service.list(PageRequest.of(1, 20, Sort.by("amount")));

            ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
            verify(transactionRepository).findAllByUserId(eq(USER_ID), captor.capture());
            assertThat(captor.getValue()).isEqualTo(PageRequest.of(1, 20,
                    Sort.by(Sort.Order.desc("transactionDate"), Sort.Order.desc("id"))));
            assertThat(result.content()).extracting(TransactionResponse::id).containsExactly(42L);
            assertThat(result.page()).isEqualTo(1);
            assertThat(result.totalElements()).isEqualTo(21);
        }
    }

    @Nested
    class Get {

        @Test
        void found_returnsTheTransaction() {
            when(transactionRepository.findByIdAndUserId(42L, USER_ID)).thenReturn(Optional.of(savedTransaction(42L)));

            TransactionResponse result = service.get(42L);

            assertThat(result.id()).isEqualTo(42L);
            assertThat(result.category().name()).isEqualTo("Food");
        }

        @Test
        void notFoundOrOwnedByAnotherUser_throwsResourceNotFound() {
            // Both cases look the same to the service: the lookup is scoped to the current user, so another
            // user's transaction is simply not found (the filter is proven in TransactionRepositoryIT)
            when(transactionRepository.findByIdAndUserId(42L, USER_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.get(42L))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessage("Transaction 42 not found");
            verify(transactionRepository, never()).findById(any());
        }
    }

    @Nested
    class Create {

        private static TransactionRequest request(TransactionType type, long categoryId) {
            return new TransactionRequest("  Weekly groceries  ", new BigDecimal("54.3"), type, categoryId,
                    LocalDate.of(2026, 6, 1), "   ");
        }

        @ParameterizedTest
        @EnumSource(TransactionType.class)
        void validRequest_isSavedWithTheCurrentUsersId_andTheNormalisedInput(TransactionType type) {
            Category category = savedCategory(3L, "Category", type);
            when(categoryRepository.findByIdAndUserId(3L, USER_ID)).thenReturn(Optional.of(category));
            when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> {
                Transaction transaction = inv.getArgument(0);
                ReflectionTestUtils.setField(transaction, "id", 42L);   // what the database would assign
                return transaction;
            });

            TransactionResponse result = service.create(request(type, 3L));

            ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
            verify(transactionRepository).save(captor.capture());
            Transaction saved = captor.getValue();
            assertThat(saved.getUserId()).isEqualTo(USER_ID);
            assertThat(saved.getCategory()).isSameAs(category);
            assertThat(saved.getType()).isEqualTo(type);
            assertThat(saved.getDescription()).isEqualTo("Weekly groceries");
            assertThat(saved.getAmount()).isEqualTo(new BigDecimal("54.30"));   // the scale is part of the input
            assertThat(saved.getNotes()).isNull();
            assertThat(result.id()).isEqualTo(42L);
        }

        @Test
        void categoryNotFoundOrOwnedByAnotherUser_throwsBusinessRule_andSavesNothing() {
            // Like get: scoped to the current user, another user's category is simply not found
            when(categoryRepository.findByIdAndUserId(99L, USER_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.create(request(EXPENSE, 99L)))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage("Category 99 does not exist");
            verify(transactionRepository, never()).save(any());
        }

        @Test
        void typeDifferentFromTheCategorys_throwsBusinessRule_andSavesNothing() {
            when(categoryRepository.findByIdAndUserId(3L, USER_ID))
                    .thenReturn(Optional.of(savedCategory(3L, "Food", EXPENSE)));

            assertThatThrownBy(() -> service.create(request(INCOME, 3L)))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage("Category 'Food' is for expense transactions, not income");
            verify(transactionRepository, never()).save(any());
        }
    }

    @Nested
    class Update {

        /** Moves the transaction to category 1, Salary (INCOME), and changes every other field too */
        private static TransactionRequest salaryRequest(long categoryId) {
            return new TransactionRequest("November pay", new BigDecimal("2500.00"), INCOME, categoryId,
                    LocalDate.of(2026, 6, 1), "Bonus included");
        }

        @Test
        void notFoundOrOwnedByAnotherUser_throwsResourceNotFound_andChecksNothingElse() {
            when(transactionRepository.findByIdAndUserId(42L, USER_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.update(42L, salaryRequest(1L)))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessage("Transaction 42 not found");
            // The URL is checked before the body: no 422 for a transaction the user can't see
            verifyNoInteractions(categoryRepository);
            verify(transactionRepository, never()).saveAndFlush(any());
        }

        @Test
        void categoryNotFoundOrOwnedByAnotherUser_throwsBusinessRule_andChangesNothing() {
            Transaction transaction = savedTransaction(42L);
            when(transactionRepository.findByIdAndUserId(42L, USER_ID)).thenReturn(Optional.of(transaction));
            when(categoryRepository.findByIdAndUserId(99L, USER_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.update(42L, salaryRequest(99L)))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage("Category 99 does not exist");
            assertThat(transaction.getCategory().getName()).isEqualTo("Food");
            verify(transactionRepository, never()).saveAndFlush(any());
        }

        @Test
        void typeDifferentFromTheNewCategorys_throwsBusinessRule_andChangesNothing() {
            Transaction transaction = savedTransaction(42L);
            when(transactionRepository.findByIdAndUserId(42L, USER_ID)).thenReturn(Optional.of(transaction));
            when(categoryRepository.findByIdAndUserId(5L, USER_ID))
                    .thenReturn(Optional.of(savedCategory(5L, "Transport", EXPENSE)));

            assertThatThrownBy(() -> service.update(42L, salaryRequest(5L)))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage("Category 'Transport' is for expense transactions, not income");
            assertThat(transaction.getDescription()).isNotEqualTo("November pay");
            verify(transactionRepository, never()).saveAndFlush(any());
        }

        @Test
        void movingAnExpenseToAnIncomeCategory_replacesEveryField_andReturnsTheFlushedState() {
            Transaction transaction = savedTransaction(42L);   // an EXPENSE in Food
            Category salary = savedCategory(1L, "Salary", INCOME);
            when(transactionRepository.findByIdAndUserId(42L, USER_ID)).thenReturn(Optional.of(transaction));
            when(categoryRepository.findByIdAndUserId(1L, USER_ID)).thenReturn(Optional.of(salary));
            Instant flushedAt = Instant.parse("2026-06-02T10:00:00Z");
            when(transactionRepository.saveAndFlush(transaction)).thenAnswer(inv -> {
                // What auditing does during the real flush. A response mapped before it would miss this value
                ReflectionTestUtils.setField(transaction, "updatedAt", flushedAt);
                return transaction;
            });

            TransactionResponse result = service.update(42L, salaryRequest(1L));

            assertThat(transaction.getCategory()).isSameAs(salary);
            assertThat(transaction.getType()).isEqualTo(INCOME);
            assertThat(transaction.getDescription()).isEqualTo("November pay");
            assertThat(transaction.getAmount()).isEqualByComparingTo("2500.00");
            assertThat(transaction.getTransactionDate()).isEqualTo(LocalDate.of(2026, 6, 1));
            assertThat(transaction.getNotes()).isEqualTo("Bonus included");
            assertThat(result.id()).isEqualTo(42L);
            assertThat(result.category().name()).isEqualTo("Salary");
            assertThat(result.updatedAt()).isEqualTo(flushedAt);
        }
    }

    @Nested
    class Delete {

        @Test
        void notFoundOrOwnedByAnotherUser_throwsResourceNotFound_andDeletesNothing() {
            when(transactionRepository.findByIdAndUserId(42L, USER_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.delete(42L))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessage("Transaction 42 not found");
            verify(transactionRepository, never()).delete(any());
            verify(transactionRepository, never()).deleteById(any());
        }

        @Test
        void found_deletesTheLoadedTransaction() {
            Transaction transaction = savedTransaction(42L);
            when(transactionRepository.findByIdAndUserId(42L, USER_ID)).thenReturn(Optional.of(transaction));

            service.delete(42L);

            verify(transactionRepository).delete(transaction);
        }
    }
}
