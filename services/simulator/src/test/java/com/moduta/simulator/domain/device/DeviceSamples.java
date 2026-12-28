package com.moduta.simulator.domain.device;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** rental과 함께 쓰는 단말 메시지 샘플(Rent API 명세서 1.3). 키는 RFC에 공개된 시험용 값이다. */
public final class DeviceSamples {

    private static final JsonNode SAMPLES = read();

    private DeviceSamples() {}

    /**
     * 샘플의 키
     *
     * @param owner {@code device}, {@code server}, {@code seal}, {@code ephemeral}
     * @param part {@code publicKey}나 {@code privateKey}
     */
    public static byte[] key(String owner, String part) {
        return Base64.getDecoder()
                .decode(SAMPLES.get("keys").get(owner).get(part).asString());
    }

    public static String serverKeyId() {
        return SAMPLES.get("keys").get("server").get("serverKeyId").asString();
    }

    /** 이름이 {@code permit.RENT}인 샘플처럼 서명한 값 하나 */
    public static JsonNode sample(String name) {
        return SAMPLES.get("signedValues")
                .valueStream()
                .filter(value -> value.get("name").asString().equals(name))
                .findFirst()
                .orElseThrow();
    }

    public static SignedValue signed(String name) {
        JsonNode sample = sample(name);
        return SignedValue.decode(
                sample.get("signedPayload").asString(), sample.get("signature").asString());
    }

    private static JsonNode read() {
        try {
            return JsonMapper.builder()
                    .build()
                    .readTree(Files.readString(Path.of("../../docs/rental/Rent_단말메시지_샘플.json")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
