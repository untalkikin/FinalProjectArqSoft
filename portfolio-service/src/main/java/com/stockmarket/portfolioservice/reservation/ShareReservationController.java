package com.stockmarket.portfolioservice.reservation;

import com.stockmarket.portfolioservice.reservation.ShareReservationService.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Ruta INTERNA del contrato Order → Portfolio para órdenes de venta: apartar y liberar títulos. Solo la llama Order
 * con un token de servicio con el scope {@code portfolio:write} (ver SecurityConfig). Idempotente por {@code orderId}.
 */
@RestController
@RequestMapping(path = "/internal/v1/portfolio/reservations", produces = MediaType.APPLICATION_JSON_VALUE)
public class ShareReservationController {

    public record ReserveRequest(
            @NotBlank @Size(max = 64) String orderId,
            @NotNull UUID userId,
            @NotBlank @Pattern(regexp = "^[A-Za-z][A-Za-z0-9.]{0,9}$", message = "debe ser un símbolo de 1 a 10 caracteres")
            String symbol,
            @NotNull @Positive Long quantity) {
    }

    public record ReservationResponse(String orderId, UUID userId, String symbol, long quantity,
                                      ShareReservationService.Status status, long availableQuantity,
                                      long reservedQuantity) {

        static ReservationResponse of(Result r) {
            return new ReservationResponse(r.reservation().orderId(), r.reservation().userId(),
                    r.reservation().symbol(), r.reservation().quantity(), r.reservation().status(),
                    r.availableQuantity(), r.reservedQuantity());
        }
    }

    private final ShareReservationService service;

    public ShareReservationController(ShareReservationService service) {
        this.service = service;
    }

    /** 201 si se apartaron los títulos; 200 si la orden ya tenía esa reserva (reintento). */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ReservationResponse> reserve(@Valid @RequestBody ReserveRequest request) {
        Result result = service.reserve(request.orderId(), request.userId(), request.symbol(), request.quantity());
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .header("Idempotent-Replayed", Boolean.toString(result.replayed()))
                .body(ReservationResponse.of(result));
    }

    @GetMapping("/{orderId}")
    public ReservationResponse get(@PathVariable String orderId) {
        return ReservationResponse.of(service.get(orderId));
    }

    /** Orden de venta cancelada: los títulos vuelven a estar disponibles. Repetirlo no cambia nada. */
    @PostMapping("/{orderId}/release")
    public ResponseEntity<ReservationResponse> release(@PathVariable String orderId) {
        Result result = service.release(orderId);
        return ResponseEntity.ok()
                .header("Idempotent-Replayed", Boolean.toString(result.replayed()))
                .body(ReservationResponse.of(result));
    }
}
