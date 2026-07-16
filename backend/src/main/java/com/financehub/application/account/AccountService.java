package com.financehub.application.account;

import com.financehub.application.exchangerate.ExchangeRateService;
import com.financehub.application.exchangerate.ExchangeRateSnapshot;
import com.financehub.domain.account.Account;
import com.financehub.domain.account.AccountRepository;
import com.financehub.domain.account.AccountType;
import com.financehub.domain.exchangerate.SupportedCurrencies;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class AccountService {

    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

    private final AccountRepository accountRepository;
    private final ExchangeRateService exchangeRateService;
    private final Clock clock;

    public AccountService(AccountRepository accountRepository,
                          ExchangeRateService exchangeRateService,
                          Clock clock) {
        this.accountRepository = accountRepository;
        this.exchangeRateService = exchangeRateService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<Account> listForUser(Long userId) {
        return accountRepository.findByUserIdOrderByIdAsc(userId);
    }

    @Transactional(readOnly = true)
    public AccountsSummaryView listWithSummary(Long userId) {
        List<Account> accounts = accountRepository.findByUserIdOrderByIdAsc(userId);
        Optional<ExchangeRateSnapshot> snapOpt = exchangeRateService.snapshot();

        Map<Long, BigDecimal> twdByAccount = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        boolean anyNonNullTwd = false;

        for (Account a : accounts) {
            BigDecimal twd = computeBalanceInTwd(a, snapOpt);
            if (twd != null) {
                twdByAccount.put(a.getId(), twd);
                total = total.add(twd);
                anyNonNullTwd = true;
            }
        }

        return new AccountsSummaryView(
                anyNonNullTwd ? total : null,
                snapOpt.map(ExchangeRateSnapshot::fetchedAt).orElse(null),
                snapOpt.map(s -> (Long) staleDays(s.fetchedAt().atZoneSameInstant(TAIPEI).toLocalDate())).orElse(null),
                twdByAccount,
                accounts
        );
    }

    private BigDecimal computeBalanceInTwd(Account a, Optional<ExchangeRateSnapshot> snapOpt) {
        if (SupportedCurrencies.HOME.equals(a.getCurrency())) {
            return a.getCurrentBalance();
        }
        if (snapOpt.isEmpty()) return null;
        BigDecimal rate = snapOpt.get().rates().get(a.getCurrency());
        if (rate == null) return null;
        return a.getCurrentBalance().multiply(rate);
    }

    private long staleDays(LocalDate fetchedDate) {
        LocalDate today = LocalDate.now(clock.withZone(TAIPEI));
        return ChronoUnit.DAYS.between(fetchedDate, today);
    }

    @Transactional(readOnly = true)
    public Account getForUser(Long userId, Long accountId) {
        return accountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new EntityNotFoundException("Account not found"));
    }

    @Transactional
    public Account create(Long userId, String name, AccountType type, String currency, BigDecimal initialBalance) {
        Account account = new Account(userId, name, type, currency,
                initialBalance == null ? BigDecimal.ZERO : initialBalance);
        return accountRepository.save(account);
    }

    @Transactional
    public Account update(Long userId, Long accountId, String name, AccountType type, String currency, BigDecimal currentBalance) {
        Account account = getForUser(userId, accountId);
        account.setName(name);
        account.setType(type);
        account.setCurrency(currency);
        if (currentBalance != null) {
            account.setCurrentBalance(currentBalance);
        }
        return account;
    }

    @Transactional
    public void delete(Long userId, Long accountId) {
        Account account = getForUser(userId, accountId);
        accountRepository.delete(account);
    }
}
