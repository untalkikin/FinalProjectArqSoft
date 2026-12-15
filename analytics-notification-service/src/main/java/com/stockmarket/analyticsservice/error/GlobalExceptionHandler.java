package com.stockmarket.analyticsservice.error;

import com.stockmarket.analyticsservice.events.EventValidationException;
import com.stockmarket.analyticsservice.notification.NotificationNotFoundException;
import com.stockmarket.analyticsservice.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Todos los errores en formato RFC 9457 con {@code code}, igual que user-service. */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(EventValidationException.class)
    ProblemDetail handleEventValidation(EventValidationException ex, HttpServletRequest request) {
        return validationProblem(ex.getErrors().stream()
                .map(e -> Map.of("field", e.field(), "message", e.message())).toList(), request.getRequestURI());
    }

    @ExceptionHandler(InvalidRequestException.class)
    ProblemDetail handleInvalidRequest(InvalidRequestException ex, HttpServletRequest request) {
        return validationProblem(ex.getErrors().stream()
                .map(e -> Map.of("field", e.field(), "message", e.message())).toList(), request.getRequestURI());
    }

    @ExceptionHandler(NotificationNotFoundException.class)
    ProblemDetail handleNotificationNotFound(NotificationNotFoundException ex, HttpServletRequest request) {
        return ProblemResponses.problem(HttpStatus.NOT_FOUND, "NOTIFICATION_NOT_FOUND", ex.getMessage(),
                request.getRequestURI());
    }

    @ExceptionHandler(CurrentUser.MissingUserIdException.class)
    ResponseEntity<ProblemDetail> handleMissingUserId(CurrentUser.MissingUserIdException ex,
                                                      HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"")
                .body(ProblemResponses.problem(HttpStatus.UNAUTHORIZED, "USER_ID_MISSING", ex.getMessage(),
                        request.getRequestURI()));
    }

    /**
     * Fallo de la base de datos (no disponible, timeout...). La transacción ya se revirtió: no queda nada a medias
     * y el evento puede reintentarse con el mismo eventId.
     */
    @ExceptionHandler(DataAccessException.class)
    ProblemDetail handleDataAccess(DataAccessException ex, HttpServletRequest request) {
        log.error("Fallo de acceso a datos en {}: {}", request.getRequestURI(), ex.getMostSpecificCause().getMessage());
        return ProblemResponses.problem(HttpStatus.SERVICE_UNAVAILABLE, "PROCESSING_FAILED",
                "No se pudo completar la operación y no se guardó ningún cambio. Reintente más tarde.",
                request.getRequestURI());
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Error no controlado", ex);
        return ProblemResponses.problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "Error interno del servidor", request.getRequestURI());
    }

    /** Errores estándar de Spring MVC (JSON mal formado, tipo incorrecto, 404 de ruta, 405...): añade {@code code}. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, @Nullable Object body, HttpHeaders headers,
                                                             HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail pd
                && (pd.getProperties() == null || !pd.getProperties().containsKey("code"))) {
            HttpStatus status = HttpStatus.resolve(statusCode.value());
            pd.setProperty("code", status != null ? status.name() : "ERROR");
        }
        return response;
    }

    private static ProblemDetail validationProblem(List<Map<String, String>> errors, String instance) {
        ProblemDetail pd = ProblemResponses.problem(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                "La solicitud no es válida", instance);
        pd.setProperty("errors", errors);
        return pd;
    }
}
