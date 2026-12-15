package com.stockmarket.analyticsservice.analytics;

import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Criterio para el ranking "acciones con mayor volumen de operaciones".
 * Por defecto {@link #OPERATIONS} (número de operaciones ejecutadas). Los empates se resuelven con los otros
 * criterios y, al final, por símbolo en orden alfabético, para que el resultado sea siempre el mismo.
 */
public enum RankingCriterion {
    OPERATIONS,
    QUANTITY,
    AMOUNT;

    public static Optional<RankingCriterion> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.of(OPERATIONS);
        }
        try {
            return Optional.of(valueOf(raw.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    Comparator<Map.Entry<String, TradeStats>> comparator() {
        Comparator<Map.Entry<String, TradeStats>> byOperations =
                Comparator.comparingLong(e -> e.getValue().operations());
        Comparator<Map.Entry<String, TradeStats>> byQuantity =
                Comparator.comparingLong(e -> e.getValue().quantity());
        Comparator<Map.Entry<String, TradeStats>> byAmount =
                Comparator.comparing(e -> e.getValue().amount());
        Comparator<Map.Entry<String, TradeStats>> primary = switch (this) {
            case OPERATIONS -> byOperations.thenComparing(byQuantity).thenComparing(byAmount);
            case QUANTITY -> byQuantity.thenComparing(byOperations).thenComparing(byAmount);
            case AMOUNT -> byAmount.thenComparing(byOperations).thenComparing(byQuantity);
        };
        return primary.reversed().thenComparing(Map.Entry::getKey);
    }
}
