package com.stockmarket.analyticsservice.security;

import java.util.UUID;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/** Si el token trae el claim de userId interno, debe ser un UUID (si no viene, no se exige). */
public class UserIdClaimValidator implements OAuth2TokenValidator<Jwt> {

    private final String claim;

    public UserIdClaimValidator(String claim) {
        this.claim = claim;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        if (!jwt.hasClaim(claim)) {
            return OAuth2TokenValidatorResult.success();
        }
        Object value = jwt.getClaims().get(claim);
        try {
            UUID.fromString(String.valueOf(value));
            return OAuth2TokenValidatorResult.success();
        } catch (IllegalArgumentException e) {
            return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN,
                    "El claim '" + claim + "' debe ser un UUID", null));
        }
    }
}
