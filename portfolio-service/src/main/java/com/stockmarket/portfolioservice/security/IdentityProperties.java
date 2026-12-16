package com.stockmarket.portfolioservice.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Claim con el UUID interno del usuario (contrato del User Service: {@code user_id}). */
@ConfigurationProperties(prefix = "app.identity")
public record IdentityProperties(@DefaultValue("user_id") String userIdClaim) {
}
