package com.stockmarket.userservice.auth;

import com.stockmarket.userservice.auth.AuthDtos.AccountPage;
import com.stockmarket.userservice.auth.AuthDtos.AccountResponse;
import com.stockmarket.userservice.auth.AuthDtos.ChangeRoleRequest;
import com.stockmarket.userservice.error.ApiException;
import com.stockmarket.userservice.identity.IdentityProperties;
import com.stockmarket.userservice.identity.IdentityResolver;
import com.stockmarket.userservice.identity.UserIdentityRepository;
import com.stockmarket.userservice.security.AuthorizationProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Datos privados de un usuario y administración de roles. Los límites de {@code limit}/{@code offset} los valida
 * Spring MVC (400 con {@code code}); no se usa {@code @Validated} para no convertirlos en 500.
 *
 * <ul>
 *   <li>{@code GET /api/v1/users/{userId}}: el propio usuario o un ADMIN. Otro INVERSIONISTA recibe 403, exista o no
 *       el usuario pedido (no se revela qué IDs existen).</li>
 *   <li>{@code /api/v1/admin/**}: solo ADMIN (regla en SecurityConfig).</li>
 * </ul>
 */
@RestController
public class AccountController {

    private static final Logger log = LoggerFactory.getLogger(AccountController.class);
    private static final String ADMIN_AUTHORITY = "ROLE_" + AuthorizationProperties.ADMIN_ROLE;

    private final UserAccountRepository accounts;
    private final IdentityResolver identityResolver;
    private final UserIdentityRepository identities;
    private final IdentityProperties identity;

    public AccountController(UserAccountRepository accounts, IdentityResolver identityResolver,
                             UserIdentityRepository identities, IdentityProperties identity) {
        this.accounts = accounts;
        this.identityResolver = identityResolver;
        this.identities = identities;
        this.identity = identity;
    }

    @GetMapping(path = "/api/v1/users/{userId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Transactional(readOnly = true)
    public AccountResponse getUser(@PathVariable UUID userId, Authentication authentication) {
        if (!isAdmin(authentication)) {
            UUID caller = identityResolver.resolveUserId((Jwt) authentication.getPrincipal());
            if (!caller.equals(userId)) {
                log.warn("Acceso denegado: userId={} intentó leer los datos de otro usuario", caller);
                throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                        "Solo puede consultar sus propios datos");
            }
        }
        return accounts.findAccount(userId).orElseThrow(this::userNotFound);
    }

    @GetMapping(path = "/api/v1/admin/users", produces = MediaType.APPLICATION_JSON_VALUE)
    @Transactional(readOnly = true)
    public AccountPage listUsers(@RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
                                 @RequestParam(defaultValue = "0") @Min(0) int offset) {
        return new AccountPage(accounts.listAccounts(limit, offset), limit, offset);
    }

    @PutMapping(path = "/api/v1/admin/users/{userId}/role", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Transactional
    public AccountResponse changeRole(@PathVariable UUID userId, @Valid @RequestBody ChangeRoleRequest request,
                                      Authentication authentication) {
        Optional<UUID> caller = callerUserId((Jwt) authentication.getPrincipal());
        if (request.role() != Role.ADMIN && caller.filter(userId::equals).isPresent()) {
            // Evita que el sistema se quede sin administradores por error.
            throw new ApiException(HttpStatus.CONFLICT, "CANNOT_DEMOTE_SELF",
                    "Un administrador no puede quitarse a sí mismo el rol ADMIN");
        }
        if (accounts.findAccount(userId).isEmpty()) {
            throw userNotFound();
        }
        if (!accounts.updateRole(userId, request.role())) {
            throw new ApiException(HttpStatus.CONFLICT, "NO_LOCAL_ACCOUNT",
                    "El usuario no tiene cuenta local (email y contraseña); su rol lo asigna su emisor");
        }
        log.info("Rol cambiado: userId={} role={} por adminUserId={}", userId, request.role(), caller.orElse(null));
        return accounts.findAccount(userId).orElseThrow(this::userNotFound);
    }

    private static boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream().anyMatch(a -> ADMIN_AUTHORITY.equals(a.getAuthority()));
    }

    /** userId del administrador: claim {@code user_id} o, si no viene, su vinculación (iss, sub). */
    private Optional<UUID> callerUserId(Jwt jwt) {
        String claimed = jwt.getClaimAsString(identity.userIdClaim());
        if (claimed != null) {
            return Optional.of(UUID.fromString(claimed));
        }
        return identities.findUserId(jwt.getClaimAsString("iss"), jwt.getSubject());
    }

    private ApiException userNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "No existe el usuario solicitado");
    }
}
