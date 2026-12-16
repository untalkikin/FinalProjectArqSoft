package com.stockmarket.portfolioservice.portfolio;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PositionRepository extends JpaRepository<Position, PositionId> {

    /** Posiciones abiertas del usuario (cantidad &gt; 0). El orden final por valor lo decide el cálculo. */
    @Query("select p from Position p where p.id.userId = :userId and p.quantity > 0 order by p.id.symbol")
    List<Position> findOpenByUserId(@Param("userId") UUID userId);

    /**
     * Bloquea la fila de la posición (SELECT ... FOR UPDATE). Dos ejecuciones distintas del mismo usuario y símbolo
     * se aplican en serie, así el precio promedio y la cantidad nunca se calculan sobre un valor desactualizado.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Position p where p.id.userId = :userId and p.id.symbol = :symbol")
    Optional<Position> findForUpdate(@Param("userId") UUID userId, @Param("symbol") String symbol);
}
