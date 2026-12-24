package com.moduta.account.infra.credential;

import static com.moduta.account.domain.AccountError.ACC_TEMPORARY_UNAVAILABLE;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.regex.Pattern;
import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;
import org.springframework.stereotype.Component;

/** F-ACC-03 로그인. Account ERD의 Argon2id PHC 형식만 받는다. */
@Component
public final class PasswordVerifier implements com.moduta.account.application.port.Passwords {
    private record Parameters(int memory, int iterations, int lanes, int size) {}

    private static final Parameters CURRENT = new Parameters(19456, 2, 1, 32);
    private static final Pattern PHC = Pattern.compile(
            "\\$argon2id\\$v=19\\$m=([0-9]+),t=([0-9]+),p=([0-9]+)\\$([A-Za-z0-9+/]+)\\$([A-Za-z0-9+/]+)");
    private final SecureRandom random = new SecureRandom();

    @Override
    public String hash(String password) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        var b64 = Base64.getEncoder().withoutPadding();
        return "$argon2id$v=19$m=19456,t=2,p=1$" + b64.encodeToString(salt) + "$"
                + b64.encodeToString(derive(password, salt, CURRENT));
    }

    @Override
    public boolean matches(String password, String phc) {
        var parts = PHC.matcher(phc);
        if (!parts.matches()) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        try {
            int memory = Integer.parseInt(parts.group(1)),
                    iterations = Integer.parseInt(parts.group(2)),
                    lanes = Integer.parseInt(parts.group(3));
            byte[] salt = Base64.getDecoder().decode(parts.group(4)),
                    hash = Base64.getDecoder().decode(parts.group(5));
            if (memory < 19456
                    || memory > 262144
                    || iterations < 2
                    || iterations > 16
                    || lanes < 1
                    || lanes > 16
                    || salt.length < 8
                    || hash.length < 16
                    || hash.length > 64) throw ACC_TEMPORARY_UNAVAILABLE.failure();
            return MessageDigest.isEqual(
                    hash, derive(password, salt, new Parameters(memory, iterations, lanes, hash.length)));
        } catch (IllegalArgumentException ex) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }

    private static byte[] derive(String password, byte[] salt, Parameters options) {
        Argon2BytesGenerator generator = new Argon2BytesGenerator();
        generator.init(new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt)
                .withMemoryAsKB(options.memory())
                .withIterations(options.iterations())
                .withParallelism(options.lanes())
                .build());
        byte[] output = new byte[options.size()];
        char[] secret = password.toCharArray();
        try {
            generator.generateBytes(secret, output);
            return output;
        } finally {
            Arrays.fill(secret, '\0');
        }
    }
}
