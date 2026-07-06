package com.financehub.domain.receipts;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

public interface ReceiptJobRepository extends JpaRepository<ReceiptJob, Long> {
    List<ReceiptJob> findTop20ByUserIdOrderByIdDesc(Long userId);
    Optional<ReceiptJob> findByIdAndUserId(Long id, Long userId);
    List<ReceiptJob> findByStatusAndExpiresAtBefore(ReceiptJobStatus status, OffsetDateTime cutoff);
}
