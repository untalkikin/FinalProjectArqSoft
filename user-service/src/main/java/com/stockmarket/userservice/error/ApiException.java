package com.stockmarket.userservice.error;

import org.springframework.http.HttpStatus;

/**
 * Error de negocio con su estado HTTP y su {@code code} estable. {@link GlobalExceptionHandler} lo convierte en
 * Problem Details (RFC 9457), igual que el resto de errores del servicio.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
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
}
