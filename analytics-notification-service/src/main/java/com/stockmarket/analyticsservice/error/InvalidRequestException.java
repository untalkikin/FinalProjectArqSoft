package com.stockmarket.analyticsservice.error;

import java.util.List;

/** Parámetros de consulta inválidos (400 VALIDATION_ERROR con la lista de errores). */
public class InvalidRequestException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient List<Error> errors;

    public InvalidRequestException(List<Error> errors) {
        super("La solicitud no es válida");
        this.errors = List.copyOf(errors);
    }

    public List<Error> getErrors() {
        return errors;
    }

    public record Error(String field, String message) {
    }
}
