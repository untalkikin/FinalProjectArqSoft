package com.stockmarket.portfolioservice.security;

import com.stockmarket.portfolioservice.error.PortfolioException;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Obtiene el {@code userId} interno del JWT validado, según el contrato del User Service: el claim {@code user_id}
 * (UUID). Si no viene, se acepta {@code sub} solo cuando es un UUID (modo "sub es el userId"). Los tokens de
 * servicio, cuyo {@code sub} es un client id, no identifican a un usuario y reciben 403.
 */
@Component
public class CurrentUser {

    private final IdentityProperties identity;

    public CurrentUser(IdentityProperties identity) {
        this.identity = identity;
    }

    public UUID requireUserId(Jwt jwt) {
        String claim = jwt.getClaimAsString(identity.userIdClaim());
        // El formato del claim ya lo garantiza UserIdClaimValidator.
        if (claim != null) {
            return UUID.fromString(claim);
        }
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw PortfolioException.userIdRequired(identity.userIdClaim());
        }
    }
}
