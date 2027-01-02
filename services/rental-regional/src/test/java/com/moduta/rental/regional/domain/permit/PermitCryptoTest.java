package com.moduta.rental.regional.domain.permit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PermitCryptoTest {

    private static final JsonNode SAMPLE = readSample();
    private static final String BIKE = "001-000123";
    private static final String KEY_ID = "rnt-001-sign-202612-v1";
    private static final byte[] INFO = "MODUTA-SESSION-KEY-V1".getBytes(UTF_8);

    @ParameterizedTest
    @ValueSource(
            strings = {
                "permitToken.RENT",
                "permitToken.RENT.reissued",
                "permitToken.TEMP_UNLOCK",
                "permit.RENT",
                "permit.TEMP_UNLOCK"
            })
    @DisplayName("API 명세서 1.3 서버 서명 키로 서명하면 샘플의 서명과 같다(D-RNT-172)")
    void signsLikeSample(String name) {
        JsonNode sample = signed(name);
        byte[] payload = Base64.getDecoder().decode(sample.get("signedPayload").asString());

        SignedText signed = new ServerSigner("001", KEY_ID, key("server", "privateKey")).sign(payload);

        assertThat(signed.signedPayload()).isEqualTo(sample.get("signedPayload").asString());
        assertThat(signed.signature()).isEqualTo(sample.get("signature").asString());
    }

    @Test
    @DisplayName("D-RNT-174 다른 지자체의 키 ID나 32바이트가 아닌 키로는 서비스가 뜨지 않고 문구에 키가 없다")
    void rejectsWrongSigningKey() {
        String privateKey = key("server", "privateKey");

        assertThatThrownBy(() -> new ServerSigner("002", KEY_ID, privateKey)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ServerSigner("001", "", privateKey)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ServerSigner("001", KEY_ID, "")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ServerSigner("001", KEY_ID, privateKey + "!"))
                .isInstanceOf(IllegalStateException.class)
                .hasNoCause()
                .hasMessageNotContaining(privateKey);
    }

    @Test
    @DisplayName("API 명세서 1.3 세션 키를 단말 임시 공개키로 암호화하고 그 자전거·요청·난수에 묶는다(D-RNT-170)")
    void sealsSessionKey() {
        byte[] sessionKey = new byte[32];
        byte[] ephemeral = bytes("ephemeral", "publicKey");
        byte[] privateKey = bytes("ephemeral", "privateKey");

        byte[] sealed = Objects.requireNonNull(HpkeBox.sealSessionKey(ephemeral, BIKE, "R", "N", sessionKey));

        assertThat(Base64.getEncoder().encodeToString(sealed)).hasSize(108);
        assertThat(HpkeBox.open(privateKey, INFO, (BIKE + "\nR\nN").getBytes(UTF_8), sealed))
                .isEqualTo(sessionKey);
        assertThat(HpkeBox.open(privateKey, INFO, (BIKE + "\nR\nM").getBytes(UTF_8), sealed))
                .isNull();
    }

    @Test
    @DisplayName("API 명세서 1.3 샘플의 세션 키를 단말 임시 개인키로 푼다")
    void opensSampleSessionKey() {
        JsonNode sample = signed("permit.RENT");
        JsonNode permit = new JsonMapper()
                .readTree(Base64.getDecoder().decode(sample.get("signedPayload").asString()));
        String aad = String.join(
                "\n",
                permit.get("bikeNo").asString(),
                permit.get("requestId").asString(),
                permit.get("deviceNonce").asString());

        assertThat(HpkeBox.open(
                        bytes("ephemeral", "privateKey"),
                        INFO,
                        aad.getBytes(UTF_8),
                        Base64.getDecoder().decode(permit.get("sessionKeyEnc").asString())))
                .isEqualTo(Base64.getDecoder().decode(sample.get("sessionKey").asString()));
    }

    @Test
    @DisplayName("F-RNT-01 E9 쓸 수 없는 단말 임시 공개키면 암호화하지 않는다")
    void rejectsUnusableEphemeralKey() {
        assertThat(HpkeBox.sealSessionKey(new byte[32], BIKE, "R", "N", new byte[32]))
                .isNull();
        assertThat(HpkeBox.sealSessionKey(new byte[31], BIKE, "R", "N", new byte[32]))
                .isNull();
    }

    @Test
    @DisplayName("D-RNT-172 봉인된 사건 기록은 새 개인키, 옛 개인키 순서로 열고 둘 다 아니면 열지 못한다")
    void opensSealedRecords() {
        byte[] sealed = Base64.getDecoder()
                .decode(signed("sealedRecords").get("signedPayload").asString());
        String current = key("seal", "privateKey");
        String other = key("ephemeral", "privateKey");

        byte[] opened = Objects.requireNonNull(new SealedRecordOpener(List.of(other, current)).open(BIKE, sealed));

        assertThat(new JsonMapper().readTree(opened).get("events").size()).isOne();
        assertThat(new SealedRecordOpener(List.of(current)).open(BIKE, sealed)).isEqualTo(opened);
        assertThat(new SealedRecordOpener(List.of(other)).open(BIKE, sealed)).isNull();
        assertThat(new SealedRecordOpener(List.of(current)).open("001-000124", sealed))
                .isNull();
        assertThatThrownBy(() -> new SealedRecordOpener(List.of())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("D-RNT-40·171 저장한 세션 키는 같은 요청 번호로만 풀리고 저장할 때마다 암호문이 다르다")
    void encryptsStoredSessionKey() {
        SessionKeyCipher cipher = new SessionKeyCipher(key("seal", "privateKey"));
        byte[] sessionKey = cipher.createSessionKey();

        byte[] encrypted = cipher.encrypt("001-R1", sessionKey);

        assertThat(sessionKey).hasSize(32);
        assertThat(cipher.decrypt("001-R1", encrypted)).isEqualTo(sessionKey);
        assertThat(cipher.encrypt("001-R1", sessionKey)).isNotEqualTo(encrypted);
        assertThatThrownBy(() -> cipher.decrypt("001-R2", encrypted)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SessionKeyCipher("")).isInstanceOf(IllegalStateException.class);
    }

    private static String key(String name, String part) {
        return SAMPLE.get("keys").get(name).get(part).asString();
    }

    private static byte[] bytes(String name, String part) {
        return Base64.getDecoder().decode(key(name, part));
    }

    private static JsonNode signed(String name) {
        return SAMPLE.get("signedValues")
                .valueStream()
                .filter(value -> value.get("name").asString().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static JsonNode readSample() {
        try {
            return new JsonMapper().readTree(Files.readString(Path.of("../../docs/rental/Rent_단말메시지_샘플.json")));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
