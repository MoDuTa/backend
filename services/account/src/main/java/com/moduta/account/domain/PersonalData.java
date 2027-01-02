package com.moduta.account.domain;

import static com.moduta.account.domain.AccountError.ACC_TEMPORARY_UNAVAILABLE;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** F-ACC-01 시민 전화번호 회원가입, F-ACC-18 지자체 MASTER 발급. D-ACC-75~77 열과 행을 묶어 저장한다. */
@Component
@RequiredArgsConstructor
public class PersonalData {
    private final Environment env;
    private final SecureRandom random = new SecureRandom();

    public long version(String purpose) {
        long v = env.getProperty("moduta.account.protection." + purpose + ".version", Long.class, 1L);
        if (v < 1) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        return v;
    }

    // D-ACC-77 교체 시 버전 번호는 연속일 필요가 없다. 보관 중인 버전 번호만 반환한다.
    public Set<Long> phoneKeyVersions() {
        var keys = Binder.get(env)
                .bind("moduta.account.protection.phone.keys", Bindable.mapOf(Long.class, String.class))
                .orElse(Map.of());
        return Set.copyOf(keys.keySet());
    }

    public Set<Long> identityKeyVersions() {
        return Binder.get(env)
                .bind("moduta.account.protection.identity.keys", Bindable.mapOf(Long.class, String.class))
                .orElse(Map.of())
                .keySet();
    }

    private byte @Nullable [] configuredKey(String purpose, long version) {
        String value = env.getProperty("moduta.account.protection." + purpose + ".keys." + version);
        if (value == null) return null;
        try {
            return Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private byte[] key(String purpose, long version) {
        var bytes = configuredKey(purpose, version);
        if (bytes == null || bytes.length != 32) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        for (String other : List.of("cipher", "phone", "identity", "birth-date", "recovery", "migration", "social")) {
            if (other.equals(purpose)) continue;
            var active = configuredKey(other, version(other));
            // Base64 패딩이 달라도 같은 키를 다른 용도로 쓰지 않는다.
            if (active != null && MessageDigest.isEqual(bytes, active)) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
        return bytes;
    }

    // F-ACC-29 P5. 대조값이 남아 있어도 검증할 키가 사라졌으면 불일치로 확정하지 않는다.
    public void requireMigrationKeys(long phone, @Nullable Long name, @Nullable Long birth) {
        key("phone", phone);
        if (name != null) key("identity", name);
        if (birth != null) key("birth-date", birth);
    }

    private static byte[] encode(String... fields) throws IOException {
        var buf = new ByteArrayOutputStream();
        var data = new DataOutputStream(buf);
        for (String field : fields) {
            var b = field.getBytes(StandardCharsets.UTF_8);
            data.writeInt(b.length);
            data.write(b);
        }
        return buf.toByteArray();
    }

    public String digest(String purpose, long version, String... fields) {
        try {
            var m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key(purpose, version), "HmacSHA256"));
            return HexFormat.of()
                    .formatHex(m.doFinal(
                            fields.length == 1 ? fields[0].getBytes(StandardCharsets.UTF_8) : encode(fields)));
        } catch (Exception e) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }

    public String randomToken(int length) {
        var bytes = new byte[length];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private Cipher cipher(int mode, byte[] header, byte[] nonce, String table, String pk, String column)
            throws GeneralSecurityException, IOException {
        var h = ByteBuffer.wrap(header);
        if (h.get() != 1) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        var c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key("cipher", h.getLong()), "AES"), new GCMParameterSpec(128, nonce));
        c.updateAAD(header);
        c.updateAAD(encode("central_account", table, pk, column));
        return c;
    }

    public byte[] seal(String table, String pk, String column, String value) {
        try {
            byte[]
                    header =
                            ByteBuffer.allocate(9)
                                    .put((byte) 1)
                                    .putLong(version("cipher"))
                                    .array(),
                    nonce = new byte[12];
            random.nextBytes(nonce);
            var bytes = cipher(Cipher.ENCRYPT_MODE, header, nonce, table, pk, column)
                    .doFinal(value.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(21 + bytes.length)
                    .put(header)
                    .put(nonce)
                    .put(bytes)
                    .array();
        } catch (Exception e) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }

    public String open(String table, String pk, String column, byte[] value) {
        return open(table, pk, column, value, ACC_TEMPORARY_UNAVAILABLE);
    }

    // 외부에서 제출한 증표만 무결성 오류를 입력 오류로 구분한다. 저장 자료는 R-ACC-16을 따른다.
    public String openReceipt(byte[] value) {
        return open("withdrawal_request", "receipt", "receipt_hash", value, AccountError.ACC_INVALID_REQUEST);
    }

    private String open(String table, String pk, String column, byte[] value, AccountError invalidTag) {
        try {
            var c = cipher(
                    Cipher.DECRYPT_MODE, Arrays.copyOf(value, 9), Arrays.copyOfRange(value, 9, 21), table, pk, column);
            return new String(c.doFinal(value, 21, value.length - 21), StandardCharsets.UTF_8);
        } catch (AEADBadTagException invalid) {
            throw invalidTag.failure();
        } catch (Exception e) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }
}
