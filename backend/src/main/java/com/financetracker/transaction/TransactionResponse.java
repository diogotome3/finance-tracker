package com.financetracker.transaction;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.financetracker.category.CategorySummary;
import com.financetracker.common.domain.TransactionType;

public record TransactionResponse (
    Long id,
    String description,
    BigDecimal amount,
    TransactionType type,
    CategorySummary category,
    LocalDate transactionDate,
    String notes,
    Instant createdAt,
    Instant updatedAt
) {}
