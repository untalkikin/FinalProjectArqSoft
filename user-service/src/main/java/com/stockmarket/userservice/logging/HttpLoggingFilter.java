package com.stockmarket.userservice.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Registra en consola cada petición HTTP que RECIBE el servicio:
 *
 * <pre>HTTP IN  POST /api/v1/auth/login -> 200 (85 ms)</pre>
 *
 * Usa el {@code X-Correlation-ID} de la petición (o genera uno) y lo devuelve en la respuesta. Se guarda en el MDC
 * ({@code cid}), así aparece en todas las líneas de log de esa petición y en las llamadas salientes a otros
 * servicios: buscando ese valor en los logs de todos los contenedores se sigue una operación de punta a punta.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class HttpLoggingFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-ID";
    public static final String MDC_KEY = "cid";
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Logger log = LoggerFactory.getLogger("http");

    public static String newCorrelationId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = request.getHeader(HEADER);
        String cid = incoming != null && VALID.matcher(incoming).matches() ? incoming : newCorrelationId();
        MDC.put(MDC_KEY, cid);
        response.setHeader(HEADER, cid);
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            if (!request.getRequestURI().startsWith("/actuator")) {
                String query = request.getQueryString() == null ? "" : "?" + request.getQueryString();
                log.info("HTTP IN  {} {}{} -> {} ({} ms)", request.getMethod(), request.getRequestURI(), query,
                        response.getStatus(), (System.nanoTime() - start) / 1_000_000);
            }
            MDC.remove(MDC_KEY);
        }
    }
}
