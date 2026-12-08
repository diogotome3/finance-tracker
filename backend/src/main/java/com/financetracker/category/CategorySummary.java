package com.financetracker.category;

/** The few category fields another resource shows when it nests a category, e.g. a transaction's category. */
public record CategorySummary (
    Long id,
    String name,
    String color
) {}
