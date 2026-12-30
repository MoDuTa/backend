package com.moduta.rental.regional.application.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.device.DeviceEvent;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.DeviceResponse;
import com.moduta.rental.regional.domain.device.NotExecutedProof;
import com.moduta.rental.regional.domain.device.SignedValue;
import com.moduta.rental.regional.domain.device.UnlockResult;
import com.moduta.rental.regional.domain.permit.SealedRecordOpener;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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

/** 앱이 전달하는 증거를 simulator와 함께 쓰는 샘플로 푼다. */
class DeviceMessageReaderTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final JsonNode SAMPLE = readSample();
    private static final String BIKE = "001-000123";
    private static final String REQUEST = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";

    private final DeviceMessageReader reader = new DeviceMessageReader(JSON);

    @ParameterizedTest
    @ValueSource(strings = {"RENT", "TEMP_UNLOCK", "STATUS_CHECK", "SESSION_END"})
    @DisplayName("API 명세서 1.3 단말 응답 샘플은 서명이 맞고 용도마다 없는 항목은 비워 읽는다")
    void readsResponse(String purpose) {
        SignedValue value = signed("deviceResponse." + purpose);

        DeviceResponse response = reader.readResponse(value);

        assertThat(deviceKey().hasSigned(value)).isTrue();
        assertThat(response.purpose().name()).isEqualTo(purpose);
        assertThat(response.bikeNo()).isEqualTo(BIKE);
        assertThat(response.isOpen()).isFalse();
        assertThat(response.unlock().isExecuted()).isFalse();
        boolean isUnlock = purpose.equals("RENT") || purpose.equals("TEMP_UNLOCK");
        assertThat(response.deviceNonce() != null).isEqualTo(isUnlock);
        assertThat(response.ephemeralPublicKey() != null).isEqualTo(isUnlock);
        assertThat(response.issueNo() == null).isEqualTo(purpose.equals("SESSION_END"));
        assertThat(response.events()).hasSize(purpose.equals("SESSION_END") ? 1 : 0);
    }

    @Test
    @DisplayName("API 명세서 1.3 미실행 증명 샘플의 permitRef는 허가값 샘플의 서명과 같다")
    void readsProof() {
        SignedValue value = signed("notExecutedProof");

        NotExecutedProof proof = reader.readProof(value);

        assertThat(deviceKey().hasSigned(value)).isTrue();
        assertThat(proof.requestId()).isEqualTo(REQUEST);
        assertThat(proof.permitRef())
                .isEqualTo(sample("permit.RENT").get("signature").asString());
    }

    @Test
    @DisplayName("API 명세서 1.3 봉인된 사건 기록 샘플을 열면 단말이 서명한 사건이 순서대로 나온다")
    void readsSealedRecords() {
        SignedValue value = signed("sealedRecords");
        SealedRecordOpener opener = new SealedRecordOpener(
                List.of(SAMPLE.get("keys").get("seal").get("privateKey").asString()));

        List<SignedValue> events = reader.readSealedEvents(Objects.requireNonNull(opener.open(BIKE, value.payload())));

        assertThat(deviceKey().hasSigned(value)).isTrue();
        assertThat(events)
                .hasSize(sample("sealedRecords").get("decoded").get("events").size())
                .allSatisfy(event -> assertThat(deviceKey().hasSigned(event)).isTrue());
        assertThat(events.stream().map(reader::readEvent).map(DeviceEvent::eventSeq))
                .isSorted()
                .startsWith(41L);
    }

    @Test
    @DisplayName("API 명세서 1.3 단말이 원문을 지운 해제 사건은 저장할 사건에서 빼고 실행했다는 사실만 읽는다")
    void readsErasedEvents() {
        DeviceResponse response = reader.readResponse(value("""
                {"purpose":"RENT","bikeNo":"%1$s","requestId":"%2$s","issueNo":2,"lockState":"OPEN","hasSession":true,
                 "recentEvents":[
                   {"eventSeq":42,"eventType":"UNLOCK_EXEC","rentalId":"%2$s","requestId":"%2$s","bootNo":3,
                    "elapsedMs":null,"content":{"purpose":"RENT","deviceNonce":null}},
                   {"eventSeq":43,"eventType":"UNLOCK_RESULT","rentalId":"%2$s","requestId":"%2$s","bootNo":3,
                    "elapsedMs":null,"content":{"purpose":"RENT","result":"OPEN_CONFIRMED","deviceNonce":null}}],
                 "bootNo":4,"elapsedMs":1000}
                """.formatted(BIKE, REQUEST)));

        assertThat(response.events()).isEmpty();
        assertThat(response.unlock().isExecuted()).isTrue();
        assertThat(response.unlock().result()).isEqualTo(UnlockResult.OPEN_CONFIRMED);
        assertThat(response.unlock().deviceNonce()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "[]", "{}", "{\"purpose\":\"OTHER\"}", "{\"purpose\":1}"})
    @DisplayName("API-RNT-04 계약과 다른 증거는 형식 오류로 거절한다")
    void rejectsMalformed(String body) {
        SignedValue value = value(body);

        for (Runnable read : List.<Runnable>of(
                () -> reader.readResponse(value),
                () -> reader.readProof(value),
                () -> reader.readEvent(value),
                () -> reader.readSealedEvents(value.payload()))) {
            assertThatThrownBy(read::run)
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_INVALID_REQUEST));
        }
    }

    private static DeviceKey deviceKey() {
        return DeviceKey.of(SAMPLE.get("keys").get("device").get("publicKey").asString());
    }

    private static SignedValue value(String body) {
        return SignedValue.of(Base64.getEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8)), "AAAA");
    }

    private static SignedValue signed(String name) {
        JsonNode sample = sample(name);
        return SignedValue.of(
                sample.get("signedPayload").asString(), sample.get("signature").asString());
    }

    private static JsonNode sample(String name) {
        for (JsonNode value : SAMPLE.get("signedValues")) {
            if (value.get("name").asString().equals(name)) {
                return value;
            }
        }
        throw new IllegalArgumentException(name);
    }

    private static JsonNode readSample() {
        try {
            return JSON.readTree(Files.readString(Path.of("../../docs/rental/Rent_단말메시지_샘플.json")));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
