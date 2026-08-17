package com.financehub.application.stock;

import com.financehub.domain.account.Account;
import com.financehub.domain.account.AccountRepository;
import com.financehub.domain.account.AccountType;
import com.financehub.domain.stock.Holding;
import com.financehub.domain.stock.HoldingRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Service
public class HoldingService {

    private final HoldingRepository holdingRepo;
    private final StockPriceService stockPriceService;
    private final AccountRepository accountRepo;

    public HoldingService(HoldingRepository holdingRepo,
                          StockPriceService stockPriceService,
                          AccountRepository accountRepo) {
        this.holdingRepo = holdingRepo;
        this.stockPriceService = stockPriceService;
        this.accountRepo = accountRepo;
    }

    @Transactional(readOnly = true)
    public List<Holding> listForAccount(Long userId, Long accountId) {
        verifyOwnership(userId, accountId);
        return holdingRepo.findByAccountIdOrderBySymbolAsc(accountId);
    }

    @Transactional
    public Holding create(Long userId, Long accountId, String symbol, BigDecimal quantity) {
        Account account = verifyOwnership(userId, accountId);
        if (account.getType() != AccountType.INVESTMENT) {
            throw new IllegalArgumentException("Holdings can only be added to INVESTMENT accounts");
        }
        return holdingRepo.save(new Holding(accountId, symbol, quantity));
    }

    @Transactional
    public Holding update(Long userId, Long accountId, Long holdingId, String symbol, BigDecimal quantity) {
        verifyOwnership(userId, accountId);
        Holding h = holdingRepo.findByIdAndAccountId(holdingId, accountId)
                .orElseThrow(() -> new EntityNotFoundException("Holding not found"));
        h.setSymbol(symbol);
        h.setQuantity(quantity);
        return h;
    }

    @Transactional
    public void delete(Long userId, Long accountId, Long holdingId) {
        verifyOwnership(userId, accountId);
        Holding h = holdingRepo.findByIdAndAccountId(holdingId, accountId)
                .orElseThrow(() -> new EntityNotFoundException("Holding not found"));
        holdingRepo.delete(h);
    }

    @Transactional(readOnly = true)
    public Map<String, BigDecimal> priceSnapshot() {
        return stockPriceService.snapshot();
    }

    private Account verifyOwnership(Long userId, Long accountId) {
        return accountRepo.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new EntityNotFoundException("Account not found"));
    }
}
