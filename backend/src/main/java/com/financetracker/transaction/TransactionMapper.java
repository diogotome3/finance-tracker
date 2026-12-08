package com.financetracker.transaction;

import org.springframework.stereotype.Component;

import com.financetracker.category.Category;
import com.financetracker.category.CategorySummary;

/**
 * Converts between transactions and their DTOs. The service resolves the category (and checks it belongs to the
 * user and has the request's type) before calling this: the mapper only copies fields.
 */
@Component
public class TransactionMapper {

    /** Reads the category's fields, so call it inside the transaction that loaded the (lazy) category. */
    public TransactionResponse toResponse(Transaction transaction) {
        return new TransactionResponse(
            transaction.getId(),
            transaction.getDescription(),
            transaction.getAmount(),
            transaction.getType(),
            toSummary(transaction.getCategory()),
            transaction.getTransactionDate(),
            transaction.getNotes(),
            transaction.getCreatedAt(),
            transaction.getUpdatedAt()
        );
    }

    public Transaction toEntity(TransactionRequest request, Category category, Long userId) {
        Transaction transaction = new Transaction(
            userId,
            category,
            request.type(),
            request.description(),
            request.amount(),
            request.transactionDate()
        );
        transaction.setNotes(request.notes());
        return transaction;
    }

    public void updateEntity(Transaction transaction, TransactionRequest request, Category category) {
        transaction.changeCategory(category, request.type());
        transaction.setDescription(request.description());
        transaction.setAmount(request.amount());
        transaction.setTransactionDate(request.transactionDate());
        transaction.setNotes(request.notes());
    }

    private CategorySummary toSummary(Category category) {
        return new CategorySummary(category.getId(), category.getName(), category.getColor());
    }
}
