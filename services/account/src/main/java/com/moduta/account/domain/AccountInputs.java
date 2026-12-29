package com.moduta.account.domain;

import static com.moduta.account.domain.AccountError.*;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** F-ACC-01 시민 가입, F-ACC-03 로그인, F-ACC-07 비밀번호 변경 공통 입력 */
public final class AccountInputs {
    private AccountInputs() {}

    public static String phone(@Nullable String value) {
        if (value == null) throw ACC_INVALID_REQUEST.failure();
        String normal = value.replaceAll("[ -]", "").replaceFirst("^[+]8210", "010");
        if (!normal.matches("010[0-9]{8}")) throw ACC_INVALID_REQUEST.failure();
        return normal;
    }

    public static String identityName(@Nullable String value) {
        if (value == null || !value.strip().matches("[^\\p{Cntrl}]{2,30}")) throw ACC_INVALID_REQUEST.failure();
        String name = value.replaceAll("(?U)\\s+", "");
        if (name.isEmpty()) throw ACC_INVALID_REQUEST.failure();
        return name;
    }

    public static String birthDate(@Nullable String value) {
        if (value == null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || value.startsWith("0000"))
            throw ACC_INVALID_REQUEST.failure();
        try {
            return LocalDate.parse(value).toString();
        } catch (DateTimeParseException e) {
            throw ACC_INVALID_REQUEST.failure();
        }
    }

    public static String login(String id) {
        if (id == null || !id.matches("[a-zA-Z][a-zA-Z0-9]{4,19}")) throw ACC_INVALID_REQUEST.failure();
        return id.toLowerCase(Locale.ROOT);
    }

    public static void password(String value) {
        if (value == null || !value.matches("(?=.*[A-Z])(?=.*[a-z])(?=.*[0-9])(?=.*[^a-zA-Z0-9])[!-~]{8,64}"))
            throw ACC_INVALID_REQUEST.failure();
    }

    public static String digest(String value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
