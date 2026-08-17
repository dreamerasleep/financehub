package com.financehub.application.account;

import com.financehub.domain.account.Account;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public record AccountsSummaryView(
        BigDecimal totalBalanceInTwd,
        OffsetDateTime ratesFetchedAt,
        Long ratesStaleDays,
        Map<Long, BigDecimal> balanceInTwdByAccountId,
        Map<Long, BigDecimal> holdingValueInTwdByAccountId,
        List<Account> accounts
) {}
