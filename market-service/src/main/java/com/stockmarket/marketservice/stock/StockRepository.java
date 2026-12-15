package com.stockmarket.marketservice.stock;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockRepository extends JpaRepository<Stock, String> {

    List<Stock> findAllByOrderBySymbolAsc();

    List<Stock> findBySymbolInOrderBySymbolAsc(Collection<String> symbols);

    /**
     * Bloquea la fila de la acción (SELECT ... FOR UPDATE). Todo cambio de precio y todo cambio de estado de sus
     * alertas toma primero este bloqueo, así se serializan por símbolo y una alerta se dispara una sola vez.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Stock s where s.symbol = :symbol")
    Optional<Stock> findForUpdate(@Param("symbol") String symbol);

    /** Bloquea todas las acciones simuladas, siempre en el mismo orden (por símbolo) para evitar interbloqueos. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Stock s where s.simulated = true order by s.symbol")
    List<Stock> findAllSimulatedForUpdate();
}
