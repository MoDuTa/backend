package com.moduta.simulator.domain.device;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.simulator.domain.device.HpkeBox.EphemeralKeys;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

class HpkeBoxTest {

    private static final byte[] PRIVATE_KEY = DeviceSamples.key("ephemeral", "privateKey");

    @ParameterizedTest
    @ValueSource(strings = {"permit.RENT", "permit.TEMP_UNLOCK"})
    @DisplayName("Rent API 명세서 1.3 D-RNT-170 rental이 암호화한 샘플의 세션 키를 단말 임시 개인키로 푼다")
    void opensSampleSessionKey(String name) {
        JsonNode permit = TestRental.json(DeviceSamples.signed(name));

        assertThat(open(PRIVATE_KEY, permit, permit.get("requestId").asString(), encrypted(permit)))
                .isEqualTo(Base64.getDecoder()
                        .decode(DeviceSamples.sample(name).get("sessionKey").asString()));
    }

    @Test
    @DisplayName("F-SIM-08 E7 다른 임시 키, 다른 요청 번호, 바뀐 암호문, 쓸 수 없는 송신 공개키, 짧은 값이면 풀지 못한다")
    void rejectsWrongCipherText() {
        JsonNode permit = TestRental.json(DeviceSamples.signed("permit.RENT"));
        String requestId = permit.get("requestId").asString();
        byte[] tampered = encrypted(permit);
        tampered[tampered.length - 1] ^= 1;

        assertThat(open(HpkeBox.createEphemeralKeys().getPrivateKey(), permit, requestId, encrypted(permit)))
                .isNull();
        assertThat(open(PRIVATE_KEY, permit, "other", encrypted(permit))).isNull();
        assertThat(open(PRIVATE_KEY, permit, requestId, tampered)).isNull();
        assertThat(open(PRIVATE_KEY, permit, requestId, new byte[80])).isNull();
        assertThat(open(PRIVATE_KEY, permit, requestId, new byte[32])).isNull();
    }

    @Test
    @DisplayName("Rent API 명세서 1.3 세션 키가 32바이트가 아니면 받지 않는다")
    void rejectsWrongKeyLength() {
        EphemeralKeys keys = HpkeBox.createEphemeralKeys();
        byte[] encrypted = HpkeBox.seal(
                keys.getPublicKey(),
                "MODUTA-SESSION-KEY-V1".getBytes(StandardCharsets.UTF_8),
                "B\nR\nN".getBytes(StandardCharsets.UTF_8),
                new byte[31]);

        assertThat(HpkeBox.openSessionKey(keys.getPrivateKey(), "B", "R", "N", encrypted))
                .isNull();
    }

    @Test
    @DisplayName("F-SIM-07 5단계 봉인 공개키로 묶은 사건 기록은 봉인 개인키로만 열리고 자전거 식별번호에 묶인다")
    void sealsRecords() {
        byte[] info = "MODUTA-SEALED-RECORDS-V1".getBytes(StandardCharsets.UTF_8);
        byte[] bikeNo = "001-000123".getBytes(StandardCharsets.UTF_8);
        byte[] records = "{\"events\":[]}".getBytes(StandardCharsets.UTF_8);

        byte[] sealed = HpkeBox.sealRecords(DeviceSamples.key("seal", "publicKey"), "001-000123", records);

        byte[] sealPrivateKey = DeviceSamples.key("seal", "privateKey");
        assertThat(sealed).hasSize(32 + records.length + 16);
        assertThat(HpkeBox.open(sealPrivateKey, info, bikeNo, sealed)).isEqualTo(records);
        assertThat(HpkeBox.open(PRIVATE_KEY, info, bikeNo, sealed)).isNull();
        assertThat(HpkeBox.open(sealPrivateKey, info, "001-000124".getBytes(StandardCharsets.UTF_8), sealed))
                .isNull();
    }

    private static byte[] open(byte[] privateKey, JsonNode permit, String requestId, byte[] encrypted) {
        return HpkeBox.openSessionKey(
                privateKey,
                permit.get("bikeNo").asString(),
                requestId,
                permit.get("deviceNonce").asString(),
                encrypted);
    }

    private static byte[] encrypted(JsonNode permit) {
        return Base64.getDecoder().decode(permit.get("sessionKeyEnc").asString());
    }
}
