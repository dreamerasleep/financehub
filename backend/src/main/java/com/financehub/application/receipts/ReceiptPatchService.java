package com.financehub.application.receipts;

import com.financehub.api.receipts.ReceiptDtos.PatchReceiptItemRequest;
import com.financehub.domain.account.AccountRepository;
import com.financehub.domain.category.CategoryRepository;
import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.domain.receipts.ReceiptJobItem;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
import com.financehub.domain.receipts.ReceiptJobItemStatus;
import com.financehub.domain.receipts.ReceiptJobRepository;
import com.financehub.domain.receipts.ReceiptJobStatus;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReceiptPatchService {

    private final ReceiptJobRepository jobRepo;
    private final ReceiptJobItemRepository itemRepo;
    private final AccountRepository accountRepo;
    private final CategoryRepository categoryRepo;

    public ReceiptPatchService(ReceiptJobRepository jobRepo,
                               ReceiptJobItemRepository itemRepo,
                               AccountRepository accountRepo,
                               CategoryRepository categoryRepo) {
        this.jobRepo = jobRepo;
        this.itemRepo = itemRepo;
        this.accountRepo = accountRepo;
        this.categoryRepo = categoryRepo;
    }

    @Transactional
    public PatchResult patch(Long userId, Long jobId, Long itemId, PatchReceiptItemRequest req) {
        ReceiptJob job = jobRepo.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new EntityNotFoundException("receipt job " + jobId));
        if (job.getStatus() != ReceiptJobStatus.PENDING) {
            throw new ReceiptJobNotPendingException(jobId);
        }
        ReceiptJobItem item = itemRepo.findByIdAndJobId(itemId, jobId)
                .orElseThrow(() -> new EntityNotFoundException("receipt item " + itemId));
        if (item.getStatus() == ReceiptJobItemStatus.COMMITTED) {
            throw new ReceiptItemNotEditableException(itemId);
        }

        if (req.amount() != null) item.setParsedAmount(req.amount());
        if (req.date() != null) item.setParsedDate(req.date());
        if (req.merchant() != null) item.setParsedMerchant(req.merchant());
        if (req.note() != null) item.setUserNote(req.note());

        if (req.accountId() != null) {
            if (accountRepo.findByIdAndUserId(req.accountId(), userId).isEmpty()) {
                throw new IllegalArgumentException("account_not_owned");
            }
            item.setUserAccountId(req.accountId());
        }
        if (req.categoryId() != null) {
            if (categoryRepo.findVisibleToUser(req.categoryId(), userId).isEmpty()) {
                throw new IllegalArgumentException("category_not_owned");
            }
            item.setUserCategoryId(req.categoryId());
        }

        if ("OK".equalsIgnoreCase(req.status())) {
            if (item.getStatus() == ReceiptJobItemStatus.ERROR) {
                if (item.getParsedAmount() == null || item.getParsedDate() == null
                        || item.getUserAccountId() == null) {
                    throw new IncompleteReceiptItemException(
                            "item " + itemId + " missing amount/date/accountId");
                }
                item.setStatus(ReceiptJobItemStatus.OK);
                item.setErrorMessage(null);
                job.setErrorCount(job.getErrorCount() - 1);
                job.setOkCount(job.getOkCount() + 1);
            }
        }

        return new PatchResult(job, item);
    }

    public record PatchResult(ReceiptJob job, ReceiptJobItem item) {}
}
