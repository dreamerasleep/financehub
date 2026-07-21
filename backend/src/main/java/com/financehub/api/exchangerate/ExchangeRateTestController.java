package com.financehub.api.exchangerate;

import com.financehub.application.exchangerate.ExchangeRateService;
import com.financehub.domain.exchangerate.ExchangeRateRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;

@RestController
@RequestMapping("/api/v1/test/exchange-rates")
@Profile("test")
@ConditionalOnProperty(name = "financehub.exchange-rate.source", havingValue = "fake")
class ExchangeRateTestController {

    private final ExchangeRateService service;
    private final ExchangeRateRepository repo;

    ExchangeRateTestController(ExchangeRateService service, ExchangeRateRepository repo) {
        this.service = service;
        this.repo = repo;
    }

    public record SetFetchedAtRequest(OffsetDateTime fetchedAt) {}

    @PostMapping("/refresh")
    ResponseEntity<Void> refresh() {
        service.refreshOnce();
        return ResponseEntity.ok().build();
    }

    @PostMapping("/set-fetched-at")
    ResponseEntity<Void> setFetchedAt(@RequestBody SetFetchedAtRequest request) {
        int rows = repo.overrideAllFetchedAt(request.fetchedAt());
        if (rows == 0) return ResponseEntity.status(HttpStatus.CONFLICT).build();
        return ResponseEntity.ok().build();
    }
}
