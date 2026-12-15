package com.stockmarket.marketservice.error;

import org.springframework.http.HttpStatus;

/** Error de negocio con estado HTTP y {@code code} estable (convención RFC 9457 + code del equipo). */
public class MarketException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public MarketException(HttpStatus status, String code, String message) {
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

    public static MarketException stockNotFound(String symbol) {
        return new MarketException(HttpStatus.NOT_FOUND, "STOCK_NOT_FOUND",
                "No existe la acción '" + symbol + "' en el catálogo");
    }

    public static MarketException alertNotFound() {
        return new MarketException(HttpStatus.NOT_FOUND, "ALERT_NOT_FOUND", "No existe la alerta");
    }

    public static MarketException alertNotActive(String status) {
        return new MarketException(HttpStatus.CONFLICT, "ALERT_NOT_ACTIVE",
                "La alerta ya no está activa (estado " + status + ")");
    }

    public static MarketException userIdRequired(String claim) {
        return new MarketException(HttpStatus.FORBIDDEN, "USER_ID_REQUIRED",
                "El token no identifica a un usuario: falta el claim '" + claim + "'");
    }

    public static MarketException badRequest(String message) {
        return new MarketException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message);
    }
}
