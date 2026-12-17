package com.stockmarket.userservice.auth;

import com.stockmarket.userservice.auth.AuthDtos.AccountResponse;
import com.stockmarket.userservice.auth.AuthDtos.LoginRequest;
import com.stockmarket.userservice.auth.AuthDtos.RegisterRequest;
import com.stockmarket.userservice.auth.AuthDtos.TokenResponse;
import com.stockmarket.userservice.auth.UserAccountRepository.Credentials;
import com.stockmarket.userservice.error.ApiException;
import com.stockmarket.userservice.identity.UserIdentityRepository;
import com.stockmarket.userservice.integration.WalletClient;
import com.stockmarket.userservice.provisioning.RequestValidationException;
import com.stockmarket.userservice.security.JwtProperties;
import com.stockmarket.userservice.security.TokenService;
import com.stockmarket.userservice.security.TokenService.IssuedToken;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registro e inicio de sesión.
 *
 * <p>Registro: en una transacción se reservan el email (credenciales), la vinculación {@code (iss, sub = userId)} y el
 * perfil. La unicidad del email en PostgreSQL decide entre registros simultáneos; las FK diferidas evitan perfiles
 * huérfanos. El rol es siempre {@link Role#INVERSIONISTA}: ADMIN solo lo asigna otro ADMIN o la configuración inicial.
 *
 * <p>Login: la respuesta y el coste son los mismos si el email no existe o si la contraseña es incorrecta (se compara
 * contra un hash ficticio), para no revelar qué emails están registrados.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserAccountRepository accounts;
    private final UserIdentityRepository identities;
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokens;
    private final JwtProperties jwt;
    private final WalletClient wallet;
    private final String dummyHash;

    public AuthService(UserAccountRepository accounts, UserIdentityRepository identities, JdbcTemplate jdbc,
                       PasswordEncoder passwordEncoder, TokenService tokens, JwtProperties jwt, WalletClient wallet) {
        this.accounts = accounts;
        this.identities = identities;
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
        this.jwt = jwt;
        this.wallet = wallet;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /**
     * Registro público de un INVERSIONISTA. Dentro de la misma transacción se abre su cartera en Wallet
     * (integración User → Wallet): si Wallet no responde, el registro se revierte con 503 y puede reintentarse.
     */
    @Transactional
    public AccountResponse register(RegisterRequest request) {
        AccountResponse account =
                createAccount(request.email(), request.password(), request.displayName(), Role.INVERSIONISTA);
        wallet.openAccount(account.userId());
        return account;
    }

    /** Crea una cuenta con el rol indicado. Lo usan el registro público y el alta inicial del administrador. */
    @Transactional
    public AccountResponse createAccount(String rawEmail, String password, String rawDisplayName, Role role) {
        String email = normalizeEmail(rawEmail);
        String displayName = rawDisplayName == null ? "" : rawDisplayName.strip();
        if (displayName.isEmpty()) {
            throw new RequestValidationException("displayName", "No puede estar vacío");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new RequestValidationException("password", "No puede superar " + BCRYPT_MAX_BYTES + " bytes");
        }

        UUID userId = UUID.randomUUID();
        if (!accounts.insertIfEmailFree(userId, email, passwordEncoder.encode(password), role)) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_ALREADY_REGISTERED", "El email ya está registrado");
        }
        // Emisor = este servicio; sub = userId. Así GET /api/v1/users/me resuelve el usuario como cualquier identidad.
        if (!identities.insertIfAbsent(jwt.issuer(), userId.toString(), userId)) {
            throw new IllegalStateException("Vinculación ya existente para un userId recién generado");
        }
        jdbc.update("INSERT INTO user_profiles (user_id, display_name) VALUES (?, ?)", userId, displayName);
        log.info("Cuenta creada userId={} role={}", userId, role);
        return accounts.findAccount(userId)
                .orElseThrow(() -> new IllegalStateException("Cuenta recién creada no encontrada"));
    }

    @Transactional(readOnly = true)
    public TokenResponse login(LoginRequest request) {
        tokens.ensureAvailable();
        Optional<Credentials> credentials = accounts.findByEmail(normalizeEmail(request.email()));
        String hash = credentials.map(Credentials::passwordHash).orElse(dummyHash);
        boolean matches = passwordEncoder.matches(request.password(), hash);
        if (credentials.isEmpty() || !matches) {
            log.info("Inicio de sesión rechazado");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email o contraseña incorrectos");
        }
        Credentials user = credentials.get();
        String subject = identities.findSubject(jwt.issuer(), user.userId())
                .orElseThrow(() -> new IllegalStateException("Cuenta sin vinculación para el emisor " + jwt.issuer()));
        IssuedToken token = tokens.issue(user.userId(), subject, user.role());
        return new TokenResponse(token.value(), "Bearer", tokens.ttlSeconds(), user.userId(), user.role());
    }

    static String normalizeEmail(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }
}
