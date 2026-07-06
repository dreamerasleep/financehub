package com.financehub.domain.receipts;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ReceiptJobItemRepository extends JpaRepository<ReceiptJobItem, Long> {
    List<ReceiptJobItem> findByJobIdOrderByItemIndexAsc(Long jobId);
    Optional<ReceiptJobItem> findByIdAndJobId(Long id, Long jobId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update ReceiptJobItem i set i.imageBytes = null where i.jobId = :jobId")
    int nullImagesForJob(@Param("jobId") Long jobId);
}
