package com.financehub.api.stock;

import com.financehub.domain.stock.Holding;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public final class StockDtos {

    private StockDtos() {}

    public record HoldingRequest(
            @NotBlank @Pattern(regexp = "[A-Z0-9.]{1,16}") String symbol,
            @NotNull @Positive BigDecimal quantity
    ) {}

    public record HoldingResponse(
            Long id,
            String symbol,
            BigDecimal quantity,
            BigDecimal priceUsd,
            BigDecimal valueUsd,
            BigDecimal valueTwd,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt
    ) {
        public static HoldingResponse from(Holding h, BigDecimal priceUsd, BigDecimal usdToTwd) {
            BigDecimal valueUsd = priceUsd != null ? h.getQuantity().multiply(priceUsd) : null;
            BigDecimal valueTwd = (valueUsd != null && usdToTwd != null)
                    ? valueUsd.multiply(usdToTwd) : null;
            return new HoldingResponse(h.getId(), h.getSymbol(), h.getQuantity(),
                    priceUsd, valueUsd, valueTwd, h.getCreatedAt(), h.getUpdatedAt());
        }
    }
}
