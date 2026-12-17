-- Estudiante 1 · Seguridad básica: credenciales de inicio de sesión y rol de cada usuario.
-- Un usuario tiene como máximo una cuenta local (email + contraseña). Los perfiles dados de alta por un emisor externo
-- (PUT /internal/v1/users/by-identity) pueden no tenerla.
-- La FK es DEFERRABLE para registrar las credenciales ANTES que el perfil en la misma transacción: así la unicidad del
-- email decide qué registro concurrente gana sin dejar perfiles huérfanos (mismo patrón que user_identities).
CREATE TABLE user_credentials (
    user_id       UUID         PRIMARY KEY,
    -- Se guarda normalizado (sin espacios y en minúsculas) para que la unicidad no dependa de mayúsculas.
    email         VARCHAR(254) NOT NULL CHECK (email = lower(btrim(email)) AND length(email) > 3),
    -- Hash BCrypt; nunca la contraseña en claro.
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(20)  NOT NULL DEFAULT 'INVERSIONISTA' CHECK (role IN ('ADMIN', 'INVERSIONISTA')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_user_credentials_email UNIQUE (email),
    CONSTRAINT fk_user_credentials_profile FOREIGN KEY (user_id)
        REFERENCES user_profiles (user_id) ON DELETE CASCADE DEFERRABLE INITIALLY DEFERRED
);

CREATE TRIGGER trg_user_credentials_updated_at
    BEFORE UPDATE ON user_credentials
    FOR EACH ROW EXECUTE FUNCTION user_profiles_touch_updated_at();
