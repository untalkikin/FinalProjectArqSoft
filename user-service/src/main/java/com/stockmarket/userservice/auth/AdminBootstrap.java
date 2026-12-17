package com.stockmarket.userservice.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Primer administrador fuera del perfil local ({@code ADMIN_EMAIL} y {@code ADMIN_PASSWORD}). El registro público
 * nunca crea ADMIN, así que sin esto no habría quién asignara roles. Idempotente: si el email ya existe no cambia
 * nada (ni la contraseña ni el rol). En local, el administrador de prueba lo crea {@code LocalSeedData}.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    @ConfigurationProperties(prefix = "app.auth.bootstrap-admin")
    public record Properties(String email, String password, @DefaultValue("Administrador") String displayName) {

        boolean enabled() {
            return StringUtils.hasText(email) && StringUtils.hasText(password);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final Properties props;
    private final AuthService auth;
    private final UserAccountRepository accounts;

    public AdminBootstrap(Properties props, AuthService auth, UserAccountRepository accounts) {
        this.props = props;
        this.auth = auth;
        this.accounts = accounts;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!props.enabled()) {
            return;
        }
        if (props.password().length() < 8) {
            throw new IllegalStateException("ADMIN_PASSWORD debe tener al menos 8 caracteres");
        }
        if (accounts.findByEmail(AuthService.normalizeEmail(props.email())).isPresent()) {
            log.info("Administrador inicial ya registrado; no se modifica");
            return;
        }
        auth.createAccount(props.email(), props.password(), props.displayName(), Role.ADMIN);
        log.info("Administrador inicial creado");
    }
}
