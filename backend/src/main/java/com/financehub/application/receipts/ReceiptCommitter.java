package com.financehub.application.receipts;

import com.financehub.api.receipts.ReceiptDtos.CommitReceiptJobResponse;
import com.financehub.application.transaction.TransactionService;
import com.financehub.domain.category.Category;
import com.financehub.domain.category.CategoryKind;
import com.financehub.domain.category.CategoryRepository;
import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.domain.receipts.ReceiptJobItem;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
import com.financehub.domain.receipts.ReceiptJobItemStatus;
import com.financehub.domain.receipts.ReceiptJobRepository;
import com.financehub.domain.receipts.ReceiptJobStatus;
import com.financehub.domain.transaction.Transaction;
import com.financehub.domain.transaction.TransactionType;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
public class ReceiptCommitter {

    private static final String DEFAULT_EXPENSE_CATEGORY = "其他支出";

    private final ReceiptJobRepository jobRepo;
    private final ReceiptJobItemRepository itemRepo;
    private final TransactionService txService;
    private final CategoryRepository categoryRepo;

    public ReceiptCommitter(ReceiptJobRepository jobRepo,
                            ReceiptJobItemRepository itemRepo,
                            TransactionService txService,
                            CategoryRepository categoryRepo) {
        this.jobRepo = jobRepo;
        this.itemRepo = itemRepo;
        this.txService = txService;
        this.categoryRepo = categoryRepo;
    }

    @Transactional
    public CommitReceiptJobResponse commit(Long userId, Long jobId, List<Long> requestedItemIds) {
        ReceiptJob job = jobRepo.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new EntityNotFoundException("receipt job " + jobId));
        if (job.getStatus() != ReceiptJobStatus.PENDING) {
            throw new ReceiptJobNotPendingException(jobId);
        }
        List<ReceiptJobItem> allItems = itemRepo.findByJobIdOrderByItemIndexAsc(jobId);

        List<ReceiptJobItem> selected;
        if (requestedItemIds == null || requestedItemIds.isEmpty()) {
            selected = allItems.stream()
                    .filter(i -> i.getStatus() == ReceiptJobItemStatus.OK)
                    .filter(i -> i.getUserAccountId() != null)
                    .toList();
        } else {
            Set<Long> wanted = Set.copyOf(requestedItemIds);
            selected = allItems.stream().filter(i -> wanted.contains(i.getId())).toList();
            if (selected.size() != wanted.size()) {
                throw new EntityNotFoundException("some itemIds not part of job " + jobId);
            }
        }

        if (selected.isEmpty()) {
            throw new NothingToCommitException();
        }

        List<Long> errorIds = selected.stream()
                .filter(i -> i.getStatus() == ReceiptJobItemStatus.ERROR)
                .map(ReceiptJobItem::getId).toList();
        if (!errorIds.isEmpty()) throw new ErrorItemSelectedException(errorIds);

        List<String> missingDescriptions = new ArrayList<>();
        for (ReceiptJobItem i : selected) {
            List<String> missing = new ArrayList<>();
            if (i.getParsedAmount() == null) missing.add("amount");
            if (i.getParsedDate() == null) missing.add("date");
            if (i.getUserAccountId() == null) missing.add("accountId");
            if (!missing.isEmpty()) {
                missingDescriptions.add("item " + i.getItemIndex() + " missing " + missing);
            }
        }
        if (!missingDescriptions.isEmpty()) {
            throw new IncompleteReceiptItemException(String.join("; ", missingDescriptions));
        }

        Long fallbackCategoryId = null;
        List<Long> txnIds = new ArrayList<>();
        for (ReceiptJobItem i : selected) {
            Long categoryId = i.getUserCategoryId();
            if (categoryId == null) {
                if (fallbackCategoryId == null) {
                    Category fallback = categoryRepo
                            .findBySystemTrueAndKindAndName(CategoryKind.EXPENSE, DEFAULT_EXPENSE_CATEGORY)
                            .orElseThrow(() -> new IllegalStateException(
                                    "system category '" + DEFAULT_EXPENSE_CATEGORY + "' not seeded"));
                    fallbackCategoryId = fallback.getId();
                }
                categoryId = fallbackCategoryId;
            }
            String note = i.getUserNote() != null && !i.getUserNote().isBlank()
                    ? i.getUserNote()
                    : i.getParsedMerchant();
            Transaction txn = txService.create(
                    userId,
                    i.getUserAccountId(),
                    null,
                    categoryId,
                    TransactionType.EXPENSE,
                    i.getParsedAmount(),
                    i.getParsedDate(),
                    note
            );
            i.setStatus(ReceiptJobItemStatus.COMMITTED);
            i.setCommittedTxnId(txn.getId());
            txnIds.add(txn.getId());
        }

        job.setStatus(ReceiptJobStatus.COMMITTED);
        job.setCommittedAt(OffsetDateTime.now());
        itemRepo.nullImagesForJob(jobId);

        return new CommitReceiptJobResponse(jobId, selected.size(), txnIds);
    }

    @Transactional
    public void cancel(Long userId, Long jobId) {
        ReceiptJob job = jobRepo.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new EntityNotFoundException("receipt job " + jobId));
        if (job.getStatus() != ReceiptJobStatus.PENDING) {
            throw new ReceiptJobNotPendingException(jobId);
        }
        job.setStatus(ReceiptJobStatus.CANCELLED);
        itemRepo.nullImagesForJob(jobId);
    }
}
