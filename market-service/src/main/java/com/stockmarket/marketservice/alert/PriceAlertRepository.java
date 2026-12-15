package com.stockmarket.marketservice.alert;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceAlertRepository extends JpaRepository<PriceAlert, UUID> {

    List<PriceAlert> findBySymbolAndStatusOrderByCreatedAtAsc(String symbol, AlertStatus status);

    List<PriceAlert> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<PriceAlert> findByUserIdAndStatusOrderByCreatedAtDesc(UUID userId, AlertStatus status);

    Optional<PriceAlert> findByIdAndUserId(UUID id, UUID userId);
}
