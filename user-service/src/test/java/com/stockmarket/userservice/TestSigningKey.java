package com.stockmarket.userservice;

import com.nimbusds.jose.jwk.RSAKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/** Clave de firma RS256 de pruebas en un PEM PKCS#8 temporal, como la que se pasa en JWT_SIGNING_KEY_PATH. */
public final class TestSigningKey {

    private static Path path;

    private TestSigningKey() {
    }

    /** Ruta de un PEM generado una sola vez por ejecución de pruebas. */
    public static synchronized String path() {
        if (path == null) {
            path = writePem(generate(2048));
        }
        return path.toString();
    }

    /** La misma clave que {@link #path()}, para firmar tokens manipulados en las pruebas. */
    public static RSAKey rsaKey() {
        return com.stockmarket.userservice.security.RsaKeys.load(path());
    }

    public static KeyPair generate(int bits) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(bits);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String pem(KeyPair keyPair) {
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(keyPair.getPrivate().getEncoded());
        return "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n";
    }

    public static Path writePem(KeyPair keyPair) {
        try {
            Path file = Files.createTempFile("jwt-signing-", ".pem");
            file.toFile().deleteOnExit();
            Files.writeString(file, pem(keyPair), StandardCharsets.US_ASCII);
            return file;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
