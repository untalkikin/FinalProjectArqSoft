package com.stockmarket.orderservice;

import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class ApiErrors {
  static ProblemDetail problem(HttpStatus status, String code, String detail) {
    ProblemDetail result = ProblemDetail.forStatusAndDetail(status, detail);
    result.setProperty("code", code);
    return result;
  }

  @ExceptionHandler(ApiException.class)
  ResponseEntity<ProblemDetail> business(ApiException ex) {
    return ResponseEntity.status(ex.status).body(problem(ex.status, ex.code, ex.getMessage()));
  }

  @ExceptionHandler({
    MethodArgumentNotValidException.class,
    HttpMessageNotReadableException.class,
    MethodArgumentTypeMismatchException.class,
    ConstraintViolationException.class,
    HandlerMethodValidationException.class
  })
  ResponseEntity<ProblemDetail> invalid(Exception ex) {
    return ResponseEntity.badRequest()
        .body(
            problem(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR",
                "Solicitud inválida; verifica campos, tipos y límites."));
  }

  @ExceptionHandler(DataAccessException.class)
  ResponseEntity<ProblemDetail> database(DataAccessException ex) {
    return ResponseEntity.status(503)
        .body(
            problem(
                HttpStatus.SERVICE_UNAVAILABLE,
                "STORAGE_UNAVAILABLE",
                "No se pudo confirmar la operación. Reintenta con la misma Idempotency-Key."));
  }
}
