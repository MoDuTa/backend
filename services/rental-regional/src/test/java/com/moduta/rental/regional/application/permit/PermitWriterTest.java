package com.moduta.rental.regional.application.permit;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.rental.regional.domain.permit.PermitPurpose;
import com.moduta.rental.regional.domain.permit.ServerSigner;
import com.moduta.rental.regional.domain.permit.SignedText;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PermitWriterTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final JsonNode SAMPLE = readSample();

    private final PermitWriter writer = new PermitWriter(
            new ServerSigner(
                    "001",
                    "rnt-001-sign-202612-v1",
                    SAMPLE.get("keys").get("server").get("privateKey").asString()),
            JSON);

    @ParameterizedTest
    @ValueSource(strings = {"permitToken.RENT", "permitToken.RENT.reissued", "permitToken.TEMP_UNLOCK"})
    @DisplayName("API 명세서 1.3 허가 토큰의 본문과 서명이 샘플과 같다")
    void writesToken(String name) {
        JsonNode sample = sample(name);
        JsonNode body = body(sample);

        assertThat(writer.writeToken(
                        PermitPurpose.valueOf(body.get("purpose").asString()),
                        body.get("bikeNo").asString(),
                        body.get("requestId").asString(),
                        body.get("issueNo").asInt()))
                .isEqualTo(signed(sample));
    }

    @ParameterizedTest
    @ValueSource(strings = {"permit.RENT", "permit.TEMP_UNLOCK"})
    @DisplayName("API 명세서 1.3 허가값의 본문과 서명이 샘플과 같다")
    void writesPermit(String name) {
        JsonNode sample = sample(name);
        JsonNode body = body(sample);

        assertThat(writer.writePermit(new PermitContent(
                        PermitPurpose.valueOf(body.get("purpose").asString()),
                        body.get("bikeNo").asString(),
                        body.get("rentalId").asString(),
                        body.get("requestId").asString(),
                        body.get("deviceNonce").asString(),
                        body.get("sessionKeyEnc").asString(),
                        body.get("sessionValidSeconds").asLong(),
                        body.get("ackSeq").asLong())))
                .isEqualTo(signed(sample));
    }

    @Test
    @DisplayName("D-RNT-174 토큰을 저장할 때 남길 서버 키 ID는 서명한 키의 것이다")
    void tellsServerKeyId() {
        assertThat(writer.serverKeyId()).isEqualTo("rnt-001-sign-202612-v1");
    }

    private static JsonNode body(JsonNode sample) {
        return JSON.readTree(
                Base64.getDecoder().decode(sample.get("signedPayload").asString()));
    }

    private static SignedText signed(JsonNode sample) {
        return new SignedText(
                sample.get("signedPayload").asString(), sample.get("signature").asString());
    }

    private static JsonNode sample(String name) {
        return SAMPLE.get("signedValues")
                .valueStream()
                .filter(value -> value.get("name").asString().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static JsonNode readSample() {
        try {
            return JSON.readTree(Files.readString(Path.of("../../docs/rental/Rent_단말메시지_샘플.json")));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
