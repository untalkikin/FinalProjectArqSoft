package com.stockmarket.analyticsservice.events;

import java.util.List;

/** El evento recibido no cumple el contrato. No se guarda nada. */
public class EventValidationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient List<FieldError> errors;

    public EventValidationException(List<FieldError> errors) {
        super("El evento no cumple el contrato");
        this.errors = List.copyOf(errors);
    }

    public EventValidationException(String field, String message) {
        this(List.of(new FieldError(field, message)));
    }

    public List<FieldError> getErrors() {
        return errors;
    }
}
