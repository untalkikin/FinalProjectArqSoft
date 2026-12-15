package com.stockmarket.analyticsservice.events;

/** Error de validación de un campo del evento (se devuelve en el 400 dentro de {@code errors}). */
public record FieldError(String field, String message) {
}
