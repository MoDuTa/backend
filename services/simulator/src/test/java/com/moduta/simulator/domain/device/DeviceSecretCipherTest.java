package com.moduta.simulator.domain.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.moduta.simulator.domain.device.DeviceSecretCipher.SecretType;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DeviceSecretCipherTest {

    private static final byte[] SECRET = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
    private static final String KEY_1 = key((byte) 1);
    private static final String KEY_2 = key((byte) 2);

    private final DeviceSecretCipher cipher = new DeviceSecretCipher("v1", Map.of("v1", KEY_1));

    @Test
    @DisplayName("D-SIM-37 nonce 12바이트, 암호문, 인증 태그 16바이트로 저장하고 같은 단말의 값으로만 풀린다")
    void encryptsForOneDevice() {
        byte[] encrypted = encrypt(cipher, "v1");

        assertThat(encrypted).hasSize(12 + 32 + 16);
        assertThat(cipher.decrypt("v1", SecretType.DEVICE_PRIVATE_KEY, "D1", encrypted))
                .isEqualTo(SECRET);
        assertThat(encrypt(cipher, "v1")).isNotEqualTo(encrypted);
        assertThatIllegalStateException()
                .isThrownBy(() -> cipher.decrypt("v1", SecretType.DEVICE_PRIVATE_KEY, "D2", encrypted));
    }

    @Test
    @DisplayName("D-SIM-37 저장한 값이 바뀌면 풀지 않는다")
    void detectsChange() {
        byte[] encrypted = encrypt(cipher, "v1");
        encrypted[20] ^= 1;

        assertThatIllegalStateException()
                .isThrownBy(() -> cipher.decrypt("v1", SecretType.DEVICE_PRIVATE_KEY, "D1", encrypted));
    }

    @Test
    @DisplayName("D-SIM-37 키를 바꾼 뒤에도 옛 이름으로 암호화한 값을 푼다")
    void readsOldKeyAfterRotation() {
        byte[] encrypted = encrypt(cipher, "v1");
        DeviceSecretCipher rotated = new DeviceSecretCipher("v2", Map.of("v1", KEY_1, "v2", KEY_2));

        assertThat(rotated.currentKeyId()).isEqualTo("v2");
        assertThat(rotated.decrypt("v1", SecretType.DEVICE_PRIVATE_KEY, "D1", encrypted))
                .isEqualTo(SECRET);
        assertThatIllegalStateException()
                .isThrownBy(() -> rotated.decrypt("v2", SecretType.DEVICE_PRIVATE_KEY, "D1", encrypted));
    }

    @Test
    @DisplayName("D-SIM-37 지금 쓰는 이름의 키가 없으면 만들지 않는다")
    void requiresCurrentKey() {
        assertThatIllegalStateException()
                .isThrownBy(() -> new DeviceSecretCipher("v2", Map.of("v1", KEY_1)))
                .withMessageContaining("moduta.simulator.encryption.keys.v2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "c2hvcnQ=", "not base64 value!"})
    @DisplayName("D-SIM-37 32바이트의 Base64가 아닌 키는 받지 않고, 오류에 값을 남기지 않는다")
    void rejectsWrongKey(String key) {
        assertThatIllegalStateException()
                .isThrownBy(() -> new DeviceSecretCipher("v1", Map.of("v1", key)))
                .withNoCause()
                .satisfies(e -> {
                    if (!key.isEmpty()) {
                        assertThat(e).hasMessageNotContaining(key);
                    }
                });
    }

    private static byte[] encrypt(DeviceSecretCipher cipher, String keyId) {
        return cipher.encrypt(keyId, SecretType.DEVICE_PRIVATE_KEY, "D1", SECRET);
    }

    private static String key(byte fill) {
        byte[] key = new byte[32];
        Arrays.fill(key, fill);
        return Base64.getEncoder().encodeToString(key);
    }
}
