package com.moduta.rental.regional.domain.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DeviceKeyTest {

    private static final Path SAMPLES = Path.of("../../docs/rental/Rent_단말메시지_샘플.json");

    private final JsonNode samples = read();
    private final DeviceKey device = DeviceKey.of(key("device"));

    @Test
    @DisplayName("API 명세서 1.3 샘플에서 단말이 서명한 값을 모두 단말 공개키로 확인한다")
    void verifiesSamples() {
        List<JsonNode> signed = samples.get("signedValues")
                .valueStream()
                .filter(value -> value.get("signer").asString().equals("device"))
                .toList();

        assertThat(signed).isNotEmpty().allSatisfy(value -> {
            assertThat(device.hasSigned(signedValue(value))).isTrue();
            assertThat(DeviceKey.of(key("server")).hasSigned(signedValue(value)))
                    .isFalse();
        });
    }

    @Test
    @DisplayName("F-RNT-16 E1 내용이 한 바이트라도 바뀌거나 서명의 길이가 틀리면 서명하지 않은 것으로 본다")
    void rejectsTampered() {
        JsonNode sample = samples.get("signedValues")
                .valueStream()
                .filter(value -> value.get("name").asString().equals("eventReport"))
                .findFirst()
                .orElseThrow();
        byte[] payload = Base64.getDecoder().decode(sample.get("signedPayload").asString());
        payload[0] ^= 1;

        assertThat(device.hasSigned(SignedValue.of(
                        Base64.getEncoder().encodeToString(payload),
                        sample.get("signature").asString())))
                .isFalse();
        assertThat(device.hasSigned(SignedValue.of(sample.get("signedPayload").asString(), "AAAA")))
                .isFalse();
    }

    @Test
    @DisplayName("API-RNT-11 단말 공개키는 32바이트의 Base64여야 한다")
    void requiresKeyLength() {
        assertThatThrownBy(() -> DeviceKey.of("AAAA")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DeviceKey.of("?".repeat(44))).isInstanceOf(IllegalArgumentException.class);
        assertThat(device).hasToString(key("device"));
    }

    private String key(String name) {
        return samples.get("keys").get(name).get("publicKey").asString();
    }

    private static SignedValue signedValue(JsonNode value) {
        return SignedValue.of(
                value.get("signedPayload").asString(), value.get("signature").asString());
    }

    private static JsonNode read() {
        try {
            return new JsonMapper().readTree(Files.readAllBytes(SAMPLES));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
