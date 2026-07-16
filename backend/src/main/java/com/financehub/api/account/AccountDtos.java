package com.financehub.api.account;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.financehub.domain.account.Account;
import com.financehub.domain.account.AccountType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public final class AccountDtos {

    private AccountDtos() {}

    public record CreateAccountRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull AccountType type,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
            BigDecimal initialBalance
    ) {}

    public record UpdateAccountRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull AccountType type,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
            BigDecimal currentBalance
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AccountResponse(
            Long id,
            String name,
            AccountType type,
            String currency,
            BigDecimal currentBalance,
            BigDecimal balanceInTwd,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt
    ) {
        public static AccountResponse from(Account a, BigDecimal balanceInTwd) {
            return new AccountResponse(a.getId(), a.getName(), a.getType(), a.getCurrency(),
                    a.getCurrentBalance(), balanceInTwd, a.getCreatedAt(), a.getUpdatedAt());
        }
        public static AccountResponse fromSingle(Account a) {
            // For single-account endpoints (get/create/update): balanceInTwd omitted (null)
            return new AccountResponse(a.getId(), a.getName(), a.getType(), a.getCurrency(),
                    a.getCurrentBalance(), null, a.getCreatedAt(), a.getUpdatedAt());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AccountsListResponse(
            String homeCurrency,
            BigDecimal totalBalanceInTwd,
            OffsetDateTime ratesFetchedAt,
            Long ratesStaleDays,
            List<AccountResponse> accounts
    ) {}
}
