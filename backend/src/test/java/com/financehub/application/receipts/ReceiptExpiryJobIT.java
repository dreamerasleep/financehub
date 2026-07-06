package com.financehub.application.receipts;

import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.domain.receipts.ReceiptJobItem;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
import com.financehub.domain.receipts.ReceiptJobItemStatus;
import com.financehub.domain.receipts.ReceiptJobRepository;
import com.financehub.domain.receipts.ReceiptJobStatus;
import com.financehub.domain.user.User;
import com.financehub.domain.user.UserRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
@Transactional
class ReceiptExpiryJobIT {

    @Autowired private ReceiptJobRepository jobRepo;
    @Autowired private ReceiptJobItemRepository itemRepo;
    @Autowired private ReceiptExpiryJob expiry;
    @Autowired private UserRepository userRepo;

    private Long userId;

    @BeforeEach
    void createOwner() {
        User u = userRepo.saveAndFlush(new User(
                "expiry-" + UUID.randomUUID() + "@t.com", "T", "hash"));
        userId = u.getId();
    }

    private ReceiptJob createJobAt(OffsetDateTime expiresAt, ReceiptJobStatus status) {
        ReceiptJob j = jobRepo.saveAndFlush(new ReceiptJob(userId));
        j.setStatus(status);
        j.setExpiresAt(expiresAt);
        jobRepo.saveAndFlush(j);
        ReceiptJobItem i = new ReceiptJobItem(j.getId(), 0, "a.jpg", "image/jpeg", new byte[]{1, 2});
        i.setStatus(ReceiptJobItemStatus.OK);
        itemRepo.saveAndFlush(i);
        return j;
    }

    @Test
    void pending_past_cutoff_is_expired_and_image_nulled() {
        OffsetDateTime now = OffsetDateTime.now();
        ReceiptJob j = createJobAt(now.minusHours(1), ReceiptJobStatus.PENDING);
        expiry.expireOnce(now);
        ReceiptJob after = jobRepo.findById(j.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(ReceiptJobStatus.EXPIRED);
        assertThat(itemRepo.findByJobIdOrderByItemIndexAsc(j.getId()).get(0).getImageBytes()).isNull();
    }

    @Test
    void pending_not_yet_expired_is_untouched() {
        OffsetDateTime now = OffsetDateTime.now();
        ReceiptJob j = createJobAt(now.plusHours(5), ReceiptJobStatus.PENDING);
        expiry.expireOnce(now);
        assertThat(jobRepo.findById(j.getId()).orElseThrow().getStatus()).isEqualTo(ReceiptJobStatus.PENDING);
    }

    @Test
    void already_committed_is_untouched() {
        OffsetDateTime now = OffsetDateTime.now();
        ReceiptJob j = createJobAt(now.minusHours(2), ReceiptJobStatus.COMMITTED);
        expiry.expireOnce(now);
        assertThat(jobRepo.findById(j.getId()).orElseThrow().getStatus()).isEqualTo(ReceiptJobStatus.COMMITTED);
    }
}
