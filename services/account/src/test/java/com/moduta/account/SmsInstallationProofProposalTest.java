package com.moduta.account;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** F-ACC-06 시민 비밀번호 재설정·F-ACC-36 시민 아이디 찾기·F-ACC-33 시민 계정 복구.
 * API 명세서 7장의 서명 제안만 합성 키로 비교한다. 현행 API는 이 증빙을 받지 않는다.
 */
class SmsInstallationProofProposalTest {
    private final String id = UUID.randomUUID().toString();
    private final Set<String> acceptedNonces = ConcurrentHashMap.newKeySet();
    private KeyPair installation;
    private PublicKey registered;

    @BeforeEach
    void issue() throws GeneralSecurityException {
        installation = newInstallation();
        registered = decode(installation.getPublic().getEncoded()).orElseThrow();
    }

    private static KeyPair newInstallation() throws GeneralSecurityException {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static Optional<PublicKey> decode(byte[] encoded) throws GeneralSecurityException {
        if (encoded == null) return Optional.empty();
        try {
            var key = (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(encoded));
            var parameters = AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec("secp256r1"));
            var expected = parameters.getParameterSpec(ECParameterSpec.class);
            return key.getParams().getCurve().equals(expected.getCurve()) ? Optional.of(key) : Optional.empty();
        } catch (InvalidKeySpecException invalid) {
            return Optional.empty();
        }
    }

    @Test
    @DisplayName("API-ACC-13·80·89 제안 · 공개키 누락·잘린 SPKI·다른 곡선의 키는 등록할 수 없다")
    void invalidKey() throws GeneralSecurityException {
        assertThat(decode(null)).isEmpty();
        var encoded = installation.getPublic().getEncoded();
        assertThat(decode(Arrays.copyOf(encoded, encoded.length - 1))).isEmpty();
        var other = KeyPairGenerator.getInstance("EC");
        other.initialize(new ECGenParameterSpec("secp384r1"));
        assertThat(decode(other.generateKeyPair().getPublic().getEncoded())).isEmpty();
    }

    private record Request(String purpose, String api, String id, String flow, String body, String key) {
        byte[] message(String nonce) throws GeneralSecurityException {
            return String.join(
                            "\n",
                            "MODUTA-SMS-v1",
                            purpose,
                            api,
                            id,
                            flow,
                            nonce,
                            digest(body),
                            key.isEmpty() ? "" : digest(key))
                    .getBytes(UTF_8);
        }

        private static String digest(String value) throws GeneralSecurityException {
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)));
        }

        @Override
        public String toString() {
            return api;
        }
    }

    // API 명세서 7장의 순서대로 적고 본문과 멱등 키의 해시는 Request.digest와 독립적으로 계산했다.
    @Test
    @DisplayName("API-ACC-14 제안 · 재설정 서명 입력은 빈 멱등 키 앞의 LF까지 UTF-8 바이트가 일치한다")
    void resetMessageBytes() throws GeneralSecurityException {
        String verificationId = "11111111-1111-4111-8111-111111111111";
        var request = new Request("RESET", "API-ACC-14", verificationId, verificationId, "{\"label\":\"테스트\"}", "");
        String expected = """
                MODUTA-SMS-v1
                RESET
                API-ACC-14
                11111111-1111-4111-8111-111111111111
                11111111-1111-4111-8111-111111111111
                22222222-2222-4222-8222-222222222222
                IFU5ubdnfxnh9-UxuCdz-u7fdxmjxRacmxFBxj55inU
                """;

        assertThat(request.message("22222222-2222-4222-8222-222222222222")).containsExactly(expected.getBytes(UTF_8));
    }

    @Test
    @DisplayName("API-ACC-83 제안 · 복구 서명 입력은 멱등 키 해시 뒤에 LF 없이 UTF-8 바이트가 일치한다")
    void recoveryMessageBytes() throws GeneralSecurityException {
        var request = new Request(
                "RECOVERY",
                "API-ACC-83",
                "11111111-1111-4111-8111-111111111111",
                "33333333-3333-4333-8333-333333333333",
                "{\"label\":\"테스트\"}",
                "retry-1");
        String expected = """
                MODUTA-SMS-v1
                RECOVERY
                API-ACC-83
                11111111-1111-4111-8111-111111111111
                33333333-3333-4333-8333-333333333333
                22222222-2222-4222-8222-222222222222
                IFU5ubdnfxnh9-UxuCdz-u7fdxmjxRacmxFBxj55inU
                OZj7242ESqAdA94Js5t7CC4DvuRpxAOHvy_tuBsYg_g""";

        assertThat(request.message("22222222-2222-4222-8222-222222222222")).containsExactly(expected.getBytes(UTF_8));
    }

    private record Proof(String nonce, String signature) {
        @Override
        public String toString() {
            return "Proof[redacted]";
        }
    }

    private static Proof sign(KeyPair app, Request request, String nonce) throws GeneralSecurityException {
        var signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(app.getPrivate());
        signer.update(request.message(nonce));
        return new Proof(nonce, Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign()));
    }

    // 발급 한 건의 공개키와 이미 접수한 nonce만 모의한다. 문자 상태와 자격 판정은 통합 테스트에서 확인한다.
    private boolean accept(Request request, Proof proof) throws GeneralSecurityException {
        if (proof == null
                || proof.signature() == null
                || proof.nonce() == null
                || !proof.nonce().matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))
            return false;
        var verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(registered);
        verifier.update(request.message(proof.nonce()));
        try {
            return verifier.verify(Base64.getUrlDecoder().decode(proof.signature()))
                    && acceptedNonces.add(proof.nonce());
        } catch (IllegalArgumentException | SignatureException malformed) {
            return false;
        }
    }

    @ParameterizedTest
    @CsvSource({"RESET,API-ACC-14", "FIND_ID,API-ACC-90", "RECOVERY,API-ACC-83"})
    @DisplayName("R-ACC-04 제안 · 다른 설치·누락·확인 서명 재사용을 거절해도 발급받은 설치는 새 서명으로 재시도한다")
    void installationAndRetry(String purpose, String api) throws GeneralSecurityException {
        var other = newInstallation();
        String flow = purpose.equals("RECOVERY") ? UUID.randomUUID().toString() : id;
        var check = new Request(purpose, "API-ACC-81", id, flow, "check", "");
        var finish = new Request(purpose, api, id, flow, "finish", purpose.equals("RECOVERY") ? "retry" : "");
        var nonce = UUID.randomUUID().toString();
        var proof = sign(installation, check, nonce);
        assertThat(accept(check, null)).isFalse();
        assertThat(accept(check, new Proof(null, proof.signature()))).isFalse();
        assertThat(accept(check, new Proof(nonce, null))).isFalse();
        assertThat(accept(check, sign(installation, check, new UUID(0, 0).toString())))
                .isFalse();
        var truncated = proof.signature().substring(0, proof.signature().length() - 4);
        assertThat(accept(check, new Proof(nonce, truncated))).isFalse();
        assertThat(accept(check, sign(other, check, nonce))).isFalse();
        assertThat(accept(finish, proof)).isFalse();
        assertThat(accept(check, proof)).isTrue();
        assertThat(accept(check, proof)).isFalse();
        assertThat(accept(check, sign(installation, check, UUID.randomUUID().toString())))
                .isTrue();

        assertThat(accept(finish, null)).isFalse();
        assertThat(accept(finish, sign(installation, finish, nonce))).isFalse();
        var next = UUID.randomUUID().toString();
        assertThat(accept(finish, sign(other, finish, next))).isFalse();
        var completion = sign(installation, finish, next);
        assertThat(accept(finish, completion)).isTrue();
        assertThat(accept(finish, completion)).isFalse();
    }

    @Test
    @DisplayName("R-ACC-04 제안 · 같은 요청과 nonce로 동시에 서명을 보내도 한 번만 접수한다")
    void concurrentProof() throws GeneralSecurityException {
        var request = new Request("RESET", "API-ACC-14", id, id, "finish", "");
        var proof = sign(installation, request, UUID.randomUUID().toString());
        var attempts = ConcurrentCalls.twice(() -> accept(request, proof));
        assertThat(attempts).extracting(ConcurrentCalls.Outcome::error).containsOnlyNulls();
        assertThat(attempts).extracting(ConcurrentCalls.Outcome::value).containsExactlyInAnyOrder(true, false);
    }

    @Test
    @DisplayName("F-ACC-33 제안 · 복구 절차 UUID를 알아도 요청 번호·목적·단계·본문·멱등 키를 바꿔 쓸 수 없다")
    void recoveryScope() throws GeneralSecurityException {
        String flow = UUID.randomUUID().toString();
        var original = new Request("RECOVERY", "API-ACC-83", id, flow, "body", "key");
        var proof = sign(installation, original, UUID.randomUUID().toString());
        for (var changed : List.of(
                new Request("RESET", "API-ACC-83", id, flow, "body", "key"),
                new Request("RECOVERY", "API-ACC-81", id, flow, "body", "key"),
                new Request("RECOVERY", "API-ACC-83", flow, flow, "body", "key"),
                new Request("RECOVERY", "API-ACC-83", id, id, "body", "key"),
                new Request("RECOVERY", "API-ACC-83", id, flow, "other", "key"),
                new Request("RECOVERY", "API-ACC-83", id, flow, "body", "other"))) {
            assertThat(accept(changed, proof)).isFalse();
        }
        assertThat(accept(original, new Proof(UUID.randomUUID().toString(), proof.signature())))
                .isFalse();
        assertThat(accept(original, proof)).isTrue();
        assertThat(accept(
                        original, sign(installation, original, UUID.randomUUID().toString())))
                .isTrue();
    }
}
