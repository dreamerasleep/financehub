package com.financehub.domain.receipts;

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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
@Transactional
class ReceiptJobMappingIT {

    @Autowired private ReceiptJobRepository jobs;
    @Autowired private ReceiptJobItemRepository items;
    @Autowired private UserRepository users;

    private Long userId;

    @BeforeEach
    void setUp() {
        User u = users.saveAndFlush(new User(
                "mapping-" + UUID.randomUUID() + "@example.com",
                "Mapping Tester",
                "hash"));
        userId = u.getId();
    }

    @Test
    void persists_job_with_defaults() {
        ReceiptJob job = jobs.saveAndFlush(new ReceiptJob(userId));
        assertThat(job.getId()).isNotNull();
        assertThat(job.getStatus()).isEqualTo(ReceiptJobStatus.PENDING);
        assertThat(job.getCreatedAt()).isNotNull();
        assertThat(job.getExpiresAt()).isAfter(job.getCreatedAt());
    }

    @Test
    void persists_item_with_image_bytes_then_nulls_them() {
        ReceiptJob job = jobs.saveAndFlush(new ReceiptJob(userId));
        ReceiptJobItem item = new ReceiptJobItem(job.getId(), 0, "a.jpg", "image/jpeg",
                new byte[]{1, 2, 3, 4});
        item.setStatus(ReceiptJobItemStatus.OK);
        item.setParsedAmount(new BigDecimal("320.00"));
        item.setParsedDate(LocalDate.of(2026, 6, 23));
        item.setParsedMerchant("全家便利商店");
        items.saveAndFlush(item);

        ReceiptJobItem loaded = items.findById(item.getId()).orElseThrow();
        assertThat(loaded.getImageBytes()).hasSize(4);
        assertThat(loaded.getParsedAmount()).isEqualByComparingTo("320.00");
        assertThat(loaded.getParsedMerchant()).isEqualTo("全家便利商店");

        items.nullImagesForJob(job.getId());
        items.flush();
        ReceiptJobItem after = items.findById(item.getId()).orElseThrow();
        assertThat(after.getImageBytes()).isNull();
    }
}
