package com.stockmarket.userservice.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Cuerpos de petición y respuesta de autenticación y cuentas (esquemas homónimos en docs/openapi.yaml). */
public final class AuthDtos {

    private AuthDtos() {
    }

    /** {@code POST /api/v1/auth/register}. El rol no se elige: siempre {@code INVERSIONISTA}. */
    public record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 8, max = 72)
            @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).*$", message = "debe contener al menos una letra y un número")
            String password,
            @NotBlank @Size(max = 100) String displayName) {

        /** Recorta los espacios del email ANTES de validar: {@code " Ana@Test.Invalid "} es un email válido. */
        public RegisterRequest {
            email = email == null ? null : email.strip();
        }
    }

    /** {@code POST /api/v1/auth/login}. */
    public record LoginRequest(
            @NotBlank @Size(max = 254) String email,
            @NotBlank @Size(max = 72) String password) {
    }

    /** Respuesta del login. Los nombres OAuth 2.0 ({@code access_token}...) coinciden con {@code /dev/tokens}. */
    public record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("token_type") String tokenType,
            @JsonProperty("expires_in") long expiresIn,
            UUID userId,
            Role role) {
    }

    /** Cuenta de usuario. {@code email} y {@code role} son nulos si el perfil se dio de alta sin cuenta local. */
    public record AccountResponse(
            UUID userId,
            String email,
            String displayName,
            Role role,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
    }

    /** {@code GET /api/v1/admin/users}. */
    public record AccountPage(List<AccountResponse> users, int limit, int offset) {
    }

    /** {@code PUT /api/v1/admin/users/{userId}/role}. */
    public record ChangeRoleRequest(@NotNull Role role) {
    }
}
