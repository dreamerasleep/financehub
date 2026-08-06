package com.financehub.api.stock;

import com.financehub.api.stock.StockDtos.HoldingRequest;
import com.financehub.api.stock.StockDtos.HoldingResponse;
import com.financehub.application.exchangerate.ExchangeRateService;
import com.financehub.application.exchangerate.ExchangeRateSnapshot;
import com.financehub.application.stock.HoldingService;
import com.financehub.domain.stock.Holding;
import com.financehub.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1/accounts/{accountId}/holdings")
public class HoldingController {

    private final HoldingService holdingService;
    private final ExchangeRateService exchangeRateService;

    public HoldingController(HoldingService holdingService, ExchangeRateService exchangeRateService) {
        this.holdingService = holdingService;
        this.exchangeRateService = exchangeRateService;
    }

    @GetMapping
    public List<HoldingResponse> list(@AuthenticationPrincipal AuthenticatedUser user,
                                      @PathVariable Long accountId) {
        Map<String, BigDecimal> prices = holdingService.priceSnapshot();
        BigDecimal usdToTwd = usdToTwd();
        return holdingService.listForAccount(user.id(), accountId).stream()
                .map(h -> HoldingResponse.from(h, prices.get(h.getSymbol()), usdToTwd))
                .toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public HoldingResponse create(@AuthenticationPrincipal AuthenticatedUser user,
                                  @PathVariable Long accountId,
                                  @RequestBody @Valid HoldingRequest req) {
        Holding h = holdingService.create(user.id(), accountId, req.symbol(), req.quantity());
        return HoldingResponse.from(h, holdingService.priceSnapshot().get(h.getSymbol()), usdToTwd());
    }

    @PutMapping("/{holdingId}")
    public HoldingResponse update(@AuthenticationPrincipal AuthenticatedUser user,
                                  @PathVariable Long accountId,
                                  @PathVariable Long holdingId,
                                  @RequestBody @Valid HoldingRequest req) {
        Holding h = holdingService.update(user.id(), accountId, holdingId, req.symbol(), req.quantity());
        return HoldingResponse.from(h, holdingService.priceSnapshot().get(h.getSymbol()), usdToTwd());
    }

    @DeleteMapping("/{holdingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AuthenticatedUser user,
                       @PathVariable Long accountId,
                       @PathVariable Long holdingId) {
        holdingService.delete(user.id(), accountId, holdingId);
    }

    private BigDecimal usdToTwd() {
        Optional<ExchangeRateSnapshot> snap = exchangeRateService.snapshot();
        return snap.map(s -> s.rates().get("USD")).orElse(null);
    }
}
