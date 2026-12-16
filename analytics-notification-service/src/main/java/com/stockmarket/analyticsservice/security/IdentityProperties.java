package com.stockmarket.analyticsservice.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Contrato de identidad (prefijo {@code app.identity}): claim con el UUID interno del usuario. */
@ConfigurationProperties(prefix = "app.identity")
public record IdentityProperties(@DefaultValue("user_id") String userIdClaim) {
}
