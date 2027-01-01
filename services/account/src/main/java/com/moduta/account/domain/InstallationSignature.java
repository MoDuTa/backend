package com.moduta.account.domain;

import static com.moduta.account.domain.AccountError.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.*;
import java.util.Arrays;
import java.util.Base64;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** F-ACC-06 시민 비밀번호 재설정·F-ACC-33 시민 계정 복구·F-ACC-36 시민 아이디 찾기. R-ACC-04 설치 서명 형식. */
public final class InstallationSignature {
    private static final Pattern NONCE =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private InstallationSignature() {}

    public static String digest(byte[] bytes) {
        try {
            return ENCODER.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }

    private static byte[] decode(String value, int limit) {
        if (value.length() > limit) throw new IllegalArgumentException();
        byte[] bytes = Base64.getUrlDecoder().decode(value);
        if (!ENCODER.encodeToString(bytes).equals(value)) throw new IllegalArgumentException();
        return bytes;
    }

    private static ECPublicKey parse(String value) throws GeneralSecurityException {
        var encoded = decode(value, 122);
        var key = (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(encoded));
        var params = AlgorithmParameters.getInstance("EC");
        params.init(new ECGenParameterSpec("secp256r1"));
        var expected = params.getParameterSpec(ECParameterSpec.class);
        if (!key.getParams().getCurve().equals(expected.getCurve()) || !Arrays.equals(key.getEncoded(), encoded))
            throw new InvalidKeySpecException();
        return key;
    }

    public static String requireKey(@Nullable String value) {
        if (value == null) throw ACC_INVALID_REQUEST.failure();
        try {
            parse(value);
            return value;
        } catch (IllegalArgumentException | InvalidKeySpecException e) {
            throw ACC_INVALID_REQUEST.failure();
        } catch (GeneralSecurityException e) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }

    public static void verify(
            String publicKey,
            String purpose,
            String api,
            String id,
            String flow,
            String nonce,
            String bodyDigest,
            String key,
            String signature) {
        if (!NONCE.matcher(nonce).matches()) throw ACC_CODE_NOT_VERIFIED.failure();
        String input = String.join(
                "\n",
                "MODUTA-SMS-v1",
                purpose,
                api,
                id,
                flow,
                nonce,
                bodyDigest,
                key.isEmpty() ? "" : digest(key.getBytes(UTF_8)));
        try {
            var verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(parse(publicKey));
            verifier.update(input.getBytes(UTF_8));
            if (!verifier.verify(decode(signature, 96))) throw ACC_CODE_NOT_VERIFIED.failure();
        } catch (IllegalArgumentException | SignatureException e) {
            throw ACC_CODE_NOT_VERIFIED.failure();
        } catch (GeneralSecurityException e) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }
}
