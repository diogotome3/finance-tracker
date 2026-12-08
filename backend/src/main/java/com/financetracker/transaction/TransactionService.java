package com.financetracker.transaction;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.financetracker.category.Category;
import com.financetracker.category.CategoryRepository;
import com.financetracker.common.exception.BusinessRuleException;
import com.financetracker.common.exception.ResourceNotFoundException;
import com.financetracker.common.security.CurrentUserProvider;
import com.financetracker.common.web.PageResponse;

@Service
@Transactional(readOnly = true)
public class TransactionService {
    private final TransactionRepository transactionRepository;
    private final CategoryRepository categoryRepository;
    private final TransactionMapper transactionMapper;
    private final CurrentUserProvider currentUserProvider;

    public TransactionService(TransactionRepository transactionRepository, CategoryRepository categoryRepository,
                              TransactionMapper transactionMapper, CurrentUserProvider currentUserProvider) {
        this.transactionRepository = transactionRepository;
        this.categoryRepository = categoryRepository;
        this.transactionMapper = transactionMapper;
        this.currentUserProvider = currentUserProvider;
    }

    /** Only the page number and size are used: the order is always newest first until Phase 6 adds sorting */
    public PageResponse<TransactionResponse> list(Pageable pageable) {
        long userId = currentUserProvider.currentUserId();
        Pageable newestFirst = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                TransactionRepository.NEWEST_FIRST);
        // Mapped here, inside the transaction, like every response this service builds
        return PageResponse.from(transactionRepository.findAllByUserId(userId, newestFirst)
                .map(transactionMapper::toResponse));
    }

    public TransactionResponse get(long id) {
        long userId = currentUserProvider.currentUserId();
        return transactionMapper.toResponse(findOwned(id, userId));
    }

    @Transactional
    public TransactionResponse create(TransactionRequest request) {
        long userId = currentUserProvider.currentUserId();
        Category category = resolveCategory(request, userId);
        Transaction transaction = transactionMapper.toEntity(request, category, userId);
        return transactionMapper.toResponse(transactionRepository.save(transaction));
    }

    /** Replaces every field (PUT). Category and type change together, so a move to the other type is allowed */
    @Transactional
    public TransactionResponse update(long id, TransactionRequest request) {
        long userId = currentUserProvider.currentUserId();
        Transaction transaction = findOwned(id, userId);
        // Every check runs before the entity is changed: a rejected update leaves it as it was
        Category category = resolveCategory(request, userId);
        transactionMapper.updateEntity(transaction, request, category);
        // Flush now, not at commit: auditing sets updatedAt during the flush, and the response is built from it
        return transactionMapper.toResponse(transactionRepository.saveAndFlush(transaction));
    }

    @Transactional
    public void delete(long id) {
        long userId = currentUserProvider.currentUserId();
        // Nothing references a transaction, so unlike categories there is no in-use rule
        transactionRepository.delete(findOwned(id, userId));
    }

    /** Another user's transaction is "not found" too, so a client can't learn which ids exist */
    private Transaction findOwned(long id, long userId) {
        return transactionRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction " + id + " not found"));
    }

    /**
     * The request's category, if it is the current user's and has the request's type. The database's composite
     * foreign key would reject both cases too, but only as a generic 409: checking here gives the client a 422 with
     * a message it can show. 422, not 404: the URL is fine, it's the body that references something invalid
     */
    private Category resolveCategory(TransactionRequest request, long userId) {
        Category category = categoryRepository.findByIdAndUserId(request.categoryId(), userId)
                .orElseThrow(() -> new BusinessRuleException("Category " + request.categoryId() + " does not exist"));
        if (category.getType() != request.type()) {
            throw new BusinessRuleException("Category '" + category.getName() + "' is for "
                    + category.getType().name().toLowerCase() + " transactions, not "
                    + request.type().name().toLowerCase());
        }
        return category;
    }
}
