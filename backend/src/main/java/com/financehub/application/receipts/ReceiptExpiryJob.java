package com.financehub.application.receipts;

import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
import com.financehub.domain.receipts.ReceiptJobRepository;
import com.financehub.domain.receipts.ReceiptJobStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

@Component
public class ReceiptExpiryJob {

    private final ReceiptJobRepository jobRepo;
    private final ReceiptJobItemRepository itemRepo;

    public ReceiptExpiryJob(ReceiptJobRepository jobRepo, ReceiptJobItemRepository itemRepo) {
        this.jobRepo = jobRepo;
        this.itemRepo = itemRepo;
    }

    @Scheduled(cron = "${financehub.receipts.expiry-cron}")
    @Transactional
    public void markExpired() {
        expireOnce(OffsetDateTime.now());
    }

    @Transactional
    public void expireOnce(OffsetDateTime now) {
        List<ReceiptJob> stale = jobRepo.findByStatusAndExpiresAtBefore(ReceiptJobStatus.PENDING, now);
        for (ReceiptJob job : stale) {
            job.setStatus(ReceiptJobStatus.EXPIRED);
            itemRepo.nullImagesForJob(job.getId());
        }
    }
}
