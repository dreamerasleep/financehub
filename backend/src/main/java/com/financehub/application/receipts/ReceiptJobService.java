package com.financehub.application.receipts;

import com.financehub.api.receipts.ReceiptDtos;
import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.domain.receipts.ReceiptJobItem;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
import com.financehub.domain.receipts.ReceiptJobItemStatus;
import com.financehub.domain.receipts.ReceiptJobRepository;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Set;

@Service
public class ReceiptJobService {

    private static final Logger log = LoggerFactory.getLogger(ReceiptJobService.class);
    private static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    private static final int MAX_FILES = 5;
    private static final Set<String> ALLOWED_MIMES =
            Set.of("image/jpeg", "image/png", "image/webp", "image/heic");

    private final ReceiptJobRepository jobRepo;
    private final ReceiptJobItemRepository itemRepo;
    private final ReceiptOcrClient ocrClient;
    private final HeicDecoder heicDecoder;

    public ReceiptJobService(ReceiptJobRepository jobRepo,
                             ReceiptJobItemRepository itemRepo,
                             ReceiptOcrClient ocrClient,
                             HeicDecoder heicDecoder) {
        this.jobRepo = jobRepo;
        this.itemRepo = itemRepo;
        this.ocrClient = ocrClient;
        this.heicDecoder = heicDecoder;
    }

    @Transactional
    public ReceiptJob upload(Long userId, List<MultipartFile> files) {
        if (files == null || files.isEmpty() || files.size() > MAX_FILES) {
            throw new IllegalArgumentException("files must be 1.." + MAX_FILES);
        }
        for (MultipartFile f : files) {
            if (f.isEmpty()) throw new IllegalArgumentException("empty file: " + f.getOriginalFilename());
            if (f.getSize() > MAX_FILE_BYTES) {
                throw new ReceiptFileTooLargeException(f.getOriginalFilename(), f.getSize());
            }
            String mime = f.getContentType();
            if (mime == null || !ALLOWED_MIMES.contains(mime.toLowerCase())) {
                throw new UnsupportedReceiptMediaTypeException(mime);
            }
        }

        byte[][] storedBytes = new byte[files.size()][];
        String[] storedMime = new String[files.size()];
        for (int i = 0; i < files.size(); i++) {
            try {
                storedBytes[i] = files.get(i).getBytes();
                storedMime[i] = files.get(i).getContentType().toLowerCase();
            } catch (IOException e) {
                throw new IllegalArgumentException("read failed for " + files.get(i).getOriginalFilename(), e);
            }
        }

        ReceiptExtractionResult[] results = new ReceiptExtractionResult[files.size()];
        int okCount = 0;
        int errorCount = 0;
        for (int i = 0; i < files.size(); i++) {
            byte[] forOcr = storedBytes[i];
            String mime = storedMime[i];
            if ("image/heic".equals(mime)) {
                try {
                    forOcr = heicDecoder.decodeToJpeg(storedBytes[i]);
                    mime = "image/jpeg";
                } catch (OcrUnavailableException e) {
                    results[i] = ReceiptExtractionResult.error("heic_decode_failed");
                    errorCount++;
                    continue;
                }
            }
            results[i] = ocrClient.extract(forOcr, mime);
            if (results[i].isError()) errorCount++; else okCount++;
        }

        if (okCount == 0 && anyMatch(results, "ocr_unavailable")) {
            log.warn("OCR unavailable — no items succeeded (userId={}, n={}, allErrors={})",
                    userId, files.size(), describeErrors(results));
            throw new OcrUnavailableException("ocr_unavailable");
        }

        ReceiptJob job = jobRepo.saveAndFlush(new ReceiptJob(userId));
        job.setItemCount(files.size());
        job.setOkCount(okCount);
        job.setErrorCount(errorCount);
        for (int i = 0; i < files.size(); i++) {
            MultipartFile f = files.get(i);
            ReceiptJobItem item = new ReceiptJobItem(
                    job.getId(), i, f.getOriginalFilename(), storedMime[i], storedBytes[i]);
            ReceiptExtractionResult r = results[i];
            if (r.isError()) {
                item.setStatus(ReceiptJobItemStatus.ERROR);
                item.setErrorMessage(r.errorCode());
            } else {
                item.setStatus(ReceiptJobItemStatus.OK);
                item.setParsedAmount(r.amount());
                item.setParsedDate(r.date());
                item.setParsedMerchant(r.merchant());
            }
            itemRepo.save(item);
            log.info("receipt item created jobId={} itemId={} status={} errorCode={}",
                    job.getId(), item.getId(), item.getStatus(), item.getErrorMessage());
        }
        return job;
    }

    @Transactional(readOnly = true)
    public ReceiptJob getJob(Long userId, Long jobId) {
        return jobRepo.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new EntityNotFoundException("receipt job " + jobId));
    }

    @Transactional(readOnly = true)
    public List<ReceiptJob> listRecent(Long userId) {
        return jobRepo.findTop20ByUserIdOrderByIdDesc(userId);
    }

    @Transactional(readOnly = true)
    public List<ReceiptJobItem> getItems(Long jobId) {
        return itemRepo.findByJobIdOrderByItemIndexAsc(jobId);
    }

    public ReceiptDtos.ReceiptJobResponse toDto(ReceiptJob job, List<ReceiptJobItem> items) {
        return new ReceiptDtos.ReceiptJobResponse(
                job.getId(),
                job.getStatus().name(),
                job.getItemCount(),
                job.getOkCount(),
                job.getErrorCount(),
                job.getCreatedAt(),
                job.getCommittedAt(),
                job.getExpiresAt(),
                items.stream().map(this::toItemDto).toList()
        );
    }

    public ReceiptDtos.ReceiptJobItemResponse toItemDto(ReceiptJobItem i) {
        return new ReceiptDtos.ReceiptJobItemResponse(
                i.getId(), i.getItemIndex(), i.getFilename(), i.getMimeType(),
                i.getStatus().name(), i.getErrorMessage(),
                i.getParsedAmount(), i.getParsedDate(), i.getParsedMerchant(),
                i.getUserAccountId(), i.getUserCategoryId(), i.getUserNote(),
                i.getCommittedTxnId()
        );
    }

    private boolean anyMatch(ReceiptExtractionResult[] results, String code) {
        for (ReceiptExtractionResult r : results) {
            if (r != null && code.equals(r.errorCode())) return true;
        }
        return false;
    }

    private String describeErrors(ReceiptExtractionResult[] results) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < results.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(results[i] == null ? "null" : results[i].errorCode());
        }
        return sb.append("]").toString();
    }
}
