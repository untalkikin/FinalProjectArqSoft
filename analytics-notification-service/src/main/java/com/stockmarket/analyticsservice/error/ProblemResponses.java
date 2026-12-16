package com.stockmarket.analyticsservice.error;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;

/**
 * Convención de errores (propuesta al equipo): RFC 9457 Problem Details
 * ({@code application/problem+json}) con una propiedad adicional {@code code} estable y legible por máquinas.
 */
public final class ProblemResponses {

    public static final String TYPE_PREFIX = "https://stockmarket.example/problems/";

    private ProblemResponses() {
    }

    public static ProblemDetail problem(HttpStatus status, String code, String detail, String instance) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setType(URI.create(TYPE_PREFIX + code.toLowerCase().replace('_', '-')));
        pd.setTitle(status.getReasonPhrase());
        pd.setInstance(URI.create(instance));
        pd.setProperty("code", code);
        return pd;
    }

    public static void write(ObjectMapper mapper, HttpServletRequest request, HttpServletResponse response,
                             HttpStatus status, String code, String detail) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), problem(status, code, detail, request.getRequestURI()));
    }
}
