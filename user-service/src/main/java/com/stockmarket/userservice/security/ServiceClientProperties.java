package com.stockmarket.userservice.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Clientes de servicio que pueden pedir un token con {@code POST /api/v1/auth/service-token} (prefijo
 * {@code app.auth}). Cada servicio tiene su propio secreto y solo los scopes que necesita (mínimo privilegio):
 *
 * <pre>
 * app.auth.service-clients.order-service.secret = ${ORDER_SERVICE_CLIENT_SECRET}
 * app.auth.service-clients.order-service.scopes = wallet:write,portfolio:write,market:events:read
 * </pre>
 *
 * Un cliente sin secreto queda deshabilitado. Los secretos llegan por variables de entorno, nunca en git.
 */
@ConfigurationProperties(prefix = "app.auth")
public record ServiceClientProperties(Map<String, Client> serviceClients) {

    /** Longitud mínima del secreto: evita secretos triviales adivinables por fuerza bruta. */
    public static final int MIN_SECRET_LENGTH = 16;

    public record Client(String secret, List<String> scopes) {

        public Client {
            scopes = scopes == null ? List.of()
                    : scopes.stream().filter(StringUtils::hasText).map(String::trim).distinct().toList();
        }

        boolean enabled() {
            return StringUtils.hasText(secret);
        }
    }

    public ServiceClientProperties {
        Map<String, Client> enabled = new LinkedHashMap<>();
        if (serviceClients != null) {
            serviceClients.forEach((id, client) -> {
                if (client == null || !client.enabled()) {
                    return;
                }
                if (client.secret().length() < MIN_SECRET_LENGTH) {
                    throw new IllegalStateException("El secreto del cliente de servicio '" + id
                            + "' debe tener al menos " + MIN_SECRET_LENGTH + " caracteres");
                }
                if (client.scopes().isEmpty()) {
                    throw new IllegalStateException("El cliente de servicio '" + id + "' no tiene scopes");
                }
                enabled.put(id, client);
            });
        }
        serviceClients = Map.copyOf(enabled);
    }

    /**
     * Devuelve el cliente si el secreto coincide. La comparación es en tiempo constante (sobre el SHA-256 de ambos
     * valores) para no filtrar por tiempos de respuesta cuántos caracteres del secreto son correctos.
     */
    public Optional<Client> authenticate(String clientId, String secret) {
        Client client = clientId == null ? null : serviceClients.get(clientId);
        String expected = client != null ? client.secret() : "cliente-inexistente-" + MIN_SECRET_LENGTH;
        boolean matches = MessageDigest.isEqual(sha256(expected), sha256(secret == null ? "" : secret));
        return client != null && matches ? Optional.of(client) : Optional.empty();
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
