package com.stockmarket.marketservice.alert;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record AlertResponse(UUID alertId,
                            UUID userId,
                            String symbol,
                            BigDecimal targetPrice,
                            AlertCondition condition,
                            AlertStatus status,
                            OffsetDateTime createdAt,
                            OffsetDateTime triggeredAt,
                            BigDecimal triggeredPrice,
                            OffsetDateTime cancelledAt) {

    public static AlertResponse from(PriceAlert a) {
        return new AlertResponse(a.getId(), a.getUserId(), a.getSymbol(), a.getTargetPrice(), a.getCondition(),
                a.getStatus(), a.getCreatedAt(), a.getTriggeredAt(), a.getTriggeredPrice(), a.getCancelledAt());
    }
}
