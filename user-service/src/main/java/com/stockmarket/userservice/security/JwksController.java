package com.stockmarket.userservice.security;

import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * JWKS público del User Service. Con {@code JWT_SIGNING_KEY_PATH}, los demás servicios lo usan como
 * {@code JWT_JWK_SET_URI=http://user-service:8081/.well-known/jwks.json} para validar los tokens del login.
 * En el perfil local (HS256) la lista está vacía: el secreto compartido nunca se publica.
 */
@RestController
public class JwksController {

    private final TokenService tokens;

    public JwksController(TokenService tokens) {
        this.tokens = tokens;
    }

    @GetMapping(path = "/.well-known/jwks.json", produces = "application/json")
    public ResponseEntity<Map<String, Object>> jwks() {
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(tokens.publicJwks());
    }
}
