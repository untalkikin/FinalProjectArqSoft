package com.stockmarket.analyticsservice.security;

import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * Obtiene el {@code userId} interno del JWT siguiendo el contrato de identidad de user-service:
 * el claim {@code user_id} (UUID). Si no viene, se acepta {@code sub} solo cuando ya es un UUID
 * (modo {@code IDENTITY_SUBJECT_IS_USER_ID=true} de user-service).
 */
@Component
public class CurrentUser {

    private final String userIdClaim;

    public CurrentUser(IdentityProperties identity) {
        this.userIdClaim = identity.userIdClaim();
    }

    public UUID userId(Jwt jwt) {
        Object claim = jwt.getClaims().get(userIdClaim);
        String candidate = claim != null ? claim.toString() : jwt.getSubject();
        try {
            return UUID.fromString(candidate);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new MissingUserIdException(userIdClaim);
        }
    }

    /** El token es válido pero no identifica a un usuario (por ejemplo, un token de servicio). */
    public static class MissingUserIdException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public MissingUserIdException(String claim) {
            super("El token no identifica a un usuario: falta el claim '" + claim + "' (UUID)");
        }
    }
}
