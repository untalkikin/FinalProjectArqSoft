package com.stockmarket.userservice.error;

import com.stockmarket.userservice.identity.InvalidIdentityException;
import com.stockmarket.userservice.profile.UserProfileNotFoundException;
import com.stockmarket.userservice.provisioning.RequestValidationException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(UserProfileNotFoundException.class)
    ProblemDetail handleProfileNotFound(UserProfileNotFoundException ex, HttpServletRequest request) {
        return ProblemResponses.problem(HttpStatus.NOT_FOUND, "USER_PROFILE_NOT_FOUND",
                ex.getMessage(), request.getRequestURI());
    }

    @ExceptionHandler(InvalidIdentityException.class)
    ResponseEntity<ProblemDetail> handleInvalidIdentity(InvalidIdentityException ex, HttpServletRequest request) {
        log.warn("Token rechazado: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.WWW_AUTHENTICATE,
                        "Bearer error=\"invalid_token\", error_description=\"" + ex.getMessage() + "\"")
                .body(ProblemResponses.problem(HttpStatus.UNAUTHORIZED, ex.getCode(),
                        ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> handleApi(ApiException ex, HttpServletRequest request) {
        return ResponseEntity.status(ex.getStatus())
                .body(ProblemResponses.problem(ex.getStatus(), ex.getCode(), ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler(RequestValidationException.class)
    ProblemDetail handleValidation(RequestValidationException ex, HttpServletRequest request) {
        return validationProblem(List.of(Map.of("field", ex.getField(), "message", ex.getMessage())),
                request.getRequestURI());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail handleConflict(DataIntegrityViolationException ex, HttpServletRequest request) {
        log.warn("Conflicto de integridad: {}", ex.getMostSpecificCause().getMessage());
        return ProblemResponses.problem(HttpStatus.CONFLICT, "IDENTITY_CONFLICT",
                "La identidad entra en conflicto con una vinculación existente", request.getRequestURI());
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Error no controlado", ex);
        return ProblemResponses.problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "Error interno del servidor", request.getRequestURI());
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                  HttpHeaders headers, HttpStatusCode status,
                                                                  WebRequest request) {
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> Map.of("field", e.getField(), "message", String.valueOf(e.getDefaultMessage())))
                .toList();
        return ResponseEntity.badRequest().body(validationProblem(errors, path(request)));
    }

    /** Errores estándar de Spring MVC (JSON mal formado, 404 de ruta, 405...): añade {@code code} por consistencia. */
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

    private static String path(WebRequest request) {
        return request instanceof ServletWebRequest swr ? swr.getRequest().getRequestURI() : "/";
    }
}
