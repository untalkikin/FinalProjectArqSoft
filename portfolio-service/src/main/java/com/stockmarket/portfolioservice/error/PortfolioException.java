package com.stockmarket.portfolioservice.error;

import org.springframework.http.HttpStatus;

/** Error de negocio con estado HTTP y {@code code} estable (convención RFC 9457 + code del equipo). */
public class PortfolioException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public PortfolioException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public static PortfolioException userIdRequired(String claim) {
        return new PortfolioException(HttpStatus.FORBIDDEN, "USER_ID_REQUIRED",
                "El token no identifica a un usuario: falta el claim '" + claim + "'");
    }

    /** Escenario "Servicio externo no disponible": no se devuelve un portafolio con precios inventados. */
    public static PortfolioException marketUnavailable(String reason) {
        return new PortfolioException(HttpStatus.SERVICE_UNAVAILABLE, "MARKET_UNAVAILABLE",
                "No se pudo obtener el precio actual del Market Service: " + reason);
    }

    /** Venta mayor que la tenencia: se rechaza completa, sin tocar la posición ni registrar la ejecución. */
    public static PortfolioException insufficientPosition(String symbol, long held, long requested) {
        return new PortfolioException(HttpStatus.CONFLICT, "INSUFFICIENT_POSITION",
                "No hay suficientes acciones de " + symbol + ": tenencia " + held + ", venta " + requested);
    }

    /** El mismo orderId llegó con datos distintos: no es un reintento, es un error del emisor. */
    public static PortfolioException orderIdConflict(String orderId) {
        return new PortfolioException(HttpStatus.CONFLICT, "EXECUTION_CONFLICT",
                "La orden " + orderId + " ya se registró con otros datos");
    }

    public static PortfolioException badRequest(String message) {
        return new PortfolioException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message);
    }
}
