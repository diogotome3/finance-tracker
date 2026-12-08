package com.financetracker.transaction;

import static org.springframework.data.domain.Sort.Order.desc;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    /** Newest first; id breaks ties between transactions on the same date, so pages don't shift between requests. */
    Sort NEWEST_FIRST = Sort.by(desc("transactionDate"), desc("id"));

    // @EntityGraph: the category is fetched in the same SELECT (a join), so the mapper can read it without a
    // LazyInitializationException, and a list doesn't run one extra query per row (N+1).
    @EntityGraph(attributePaths = "category")
    Page<Transaction> findAllByUserId(Long userId, Pageable pageable);

    @EntityGraph(attributePaths = "category")
    Optional<Transaction> findByIdAndUserId(Long id, Long userId);

    // "CategoryId" is resolved as the nested path category.id; Hibernate reads the
    // category_id column directly, without joining categories.
    boolean existsByCategoryId(Long categoryId);

    long countByCategoryId(Long categoryId);
}
