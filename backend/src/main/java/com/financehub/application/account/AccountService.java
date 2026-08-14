package com.financehub.application.account;

import com.financehub.application.exchangerate.ExchangeRateService;
import com.financehub.application.exchangerate.ExchangeRateSnapshot;
import com.financehub.application.stock.StockPriceService;
import com.financehub.domain.account.Account;
import com.financehub.domain.account.AccountRepository;
import com.financehub.domain.account.AccountType;
import com.financehub.domain.exchangerate.SupportedCurrencies;
import com.financehub.domain.stock.Holding;
import com.financehub.domain.stock.HoldingRepository;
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
    private final StockPriceService stockPriceService;
    private final HoldingRepository holdingRepo;
    private final Clock clock;

    public AccountService(AccountRepository accountRepository,
                          ExchangeRateService exchangeRateService,
                          StockPriceService stockPriceService,
                          HoldingRepository holdingRepo,
                          Clock clock) {
        this.accountRepository = accountRepository;
        this.exchangeRateService = exchangeRateService;
        this.stockPriceService = stockPriceService;
        this.holdingRepo = holdingRepo;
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
        Map<String, BigDecimal> stockPrices = stockPriceService.snapshot();
        BigDecimal usdToTwd = snapOpt.map(s -> s.rates().get("USD")).orElse(null);

        Map<Long, BigDecimal> twdByAccount = new HashMap<>();
        Map<Long, BigDecimal> holdingValueById = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        boolean anyNonNullTwd = false;

        for (Account a : accounts) {
            BigDecimal cashTwd = computeBalanceInTwd(a, snapOpt);
            if (cashTwd != null) {
                twdByAccount.put(a.getId(), cashTwd);
                total = total.add(cashTwd);
                anyNonNullTwd = true;
            }
            if (AccountType.INVESTMENT.equals(a.getType())) {
                List<Holding> holdings = holdingRepo.findByAccountIdOrderBySymbolAsc(a.getId());
                BigDecimal holdingTwd = computeHoldingValue(holdings, stockPrices, usdToTwd);
                if (holdingTwd != null) {
                    holdingValueById.put(a.getId(), holdingTwd);
                    total = total.add(holdingTwd);
                    anyNonNullTwd = true;
                }
            }
        }

        return new AccountsSummaryView(
                anyNonNullTwd ? total : null,
                snapOpt.map(ExchangeRateSnapshot::fetchedAt).orElse(null),
                snapOpt.map(s -> (Long) staleDays(s.fetchedAt().atZoneSameInstant(TAIPEI).toLocalDate())).orElse(null),
                twdByAccount,
                holdingValueById,
                accounts
        );
    }

    private BigDecimal computeHoldingValue(List<Holding> holdings,
                                           Map<String, BigDecimal> prices,
                                           BigDecimal usdToTwd) {
        if (holdings.isEmpty() || usdToTwd == null) return null;
        BigDecimal sum = BigDecimal.ZERO;
        boolean anyValued = false;
        for (Holding h : holdings) {
            BigDecimal price = prices.get(h.getSymbol());
            if (price != null) {
                sum = sum.add(h.getQuantity().multiply(price).multiply(usdToTwd));
                anyValued = true;
            }
        }
        return anyValued ? sum : null;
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
