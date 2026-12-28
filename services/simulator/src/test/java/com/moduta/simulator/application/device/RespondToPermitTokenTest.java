package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.BIKE;
import static com.moduta.simulator.application.device.AppFixture.NEXT_RENTAL;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.dto.RespondToPermitTokenResult;
import com.moduta.simulator.application.device.dto.RespondToPermitTokenResult.Outcome;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestKeys;
import com.moduta.simulator.domain.device.TestRental;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class RespondToPermitTokenTest {

    @Autowired
    RespondToPermitToken respondToPermitToken;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private String deviceId;

    @BeforeEach
    void createDevice() {
        clock.moveTo(START.toZonedDateTime());
        deviceId = app.createDevice();
        clock.moveTo(START.plusHours(2).toZonedDateTime());
    }

    @Test
    @DisplayName("F-SIM-07 허가 토큰을 확인하고 10초짜리 난수와 임시 공개키를 담아 단말 키로 서명해 답한다")
    void respondsWithNonce() {
        RespondToPermitTokenResult result = app.sendToken("RENT", RENTAL, 3);

        assertThat(result.getResult()).isEqualTo(Outcome.OK);
        assertThat(result.getSealedRecords()).isNull();
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), result.getDeviceResponse()))
                .isTrue();
        JsonNode response = TestRental.json(result.getDeviceResponse());
        assertThat(response.get("purpose").asString()).isEqualTo("RENT");
        assertThat(response.get("bikeNo").asString()).isEqualTo(BIKE);
        assertThat(response.get("requestId").asString()).isEqualTo(RENTAL);
        assertThat(response.get("issueNo").asInt()).isEqualTo(3);
        assertThat(bytes(response, "deviceNonce")).hasSize(16);
        assertThat(bytes(response, "ephemeralPublicKey")).hasSize(32);
        assertThat(response.get("lockState").asString()).isEqualTo("LOCKED");
        assertThat(response.get("hasSession").asBoolean()).isFalse();
        assertThat(response.get("recentEvents")).isEmpty();
        assertThat(response.get("bootNo").asLong()).isEqualTo(1);
        assertThat(response.get("elapsedMs").asLong()).isEqualTo(7_200_000);
        Map<String, Object> attempt = app.attempt(RENTAL);
        assertThat(attempt).containsEntry("status", "ISSUED").containsEntry("issue_no", 3);
        assertThat((byte[]) attempt.get("nonce")).isEqualTo(bytes(response, "deviceNonce"));
        assertThat(((Timestamp) attempt.get("nonce_expires_at")).toInstant())
                .isEqualTo(START.plusHours(2).plusSeconds(10).toInstant());
    }

    @Test
    @DisplayName("F-SIM-07 3단계 해제하지 않은 같은 요청이 다시 오면 새 난수를 내고 이전 난수와 임시 키를 버린다")
    void replacesNonce() {
        JsonNode first = TestRental.json(app.respondToRent(RENTAL));

        JsonNode second = TestRental.json(app.sendToken("RENT", RENTAL, 2).getDeviceResponse());

        assertThat(second.get("deviceNonce")).isNotEqualTo(first.get("deviceNonce"));
        assertThat(second.get("ephemeralPublicKey")).isNotEqualTo(first.get("ephemeralPublicKey"));
        assertThat(app.devices().count("unlock_attempt")).isOne();
        assertThat((byte[]) app.attempt(RENTAL).get("nonce")).isEqualTo(bytes(second, "deviceNonce"));
        assertThat(app.attempt(RENTAL)).containsEntry("issue_no", 2);
    }

    @Test
    @DisplayName("F-SIM-07 A1 상태 확인 용도면 난수와 임시 공개키를 만들지 않고 지금 상태만 답한다")
    void answersStatusCheck() {
        app.rent(RENTAL);

        JsonNode response =
                TestRental.json(app.sendToken("STATUS_CHECK", NEXT_RENTAL, 1).getDeviceResponse());

        assertThat(response.has("deviceNonce")).isFalse();
        assertThat(response.has("ephemeralPublicKey")).isFalse();
        assertThat(response.get("lockState").asString()).isEqualTo("OPEN");
        assertThat(response.get("hasSession").asBoolean()).isTrue();
        assertThat(response.get("recentEvents")).isEmpty();
        assertThat(app.devices().count("unlock_attempt")).isOne();
    }

    @Test
    @DisplayName("F-SIM-07 A2 이미 해제를 실행한 요청이면 난수 없이 남아 있는 해제 실행과 결과의 원문 값을 담고 기록을 바꾸지 않는다")
    void answersExecutedRequest() {
        SignedValue unlockResult = app.rent(RENTAL).getUnlockResult();
        Map<String, Object> before = app.attempt(RENTAL);
        clock.moveTo(START.plusHours(3).toZonedDateTime());

        RespondToPermitTokenResult result = app.sendToken("RENT", RENTAL, 2);

        JsonNode response = TestRental.json(result.getDeviceResponse());
        assertThat(response.get("issueNo").asInt()).isEqualTo(2);
        assertThat(response.has("deviceNonce")).isFalse();
        assertThat(response.has("ephemeralPublicKey")).isFalse();
        assertThat(response.get("recentEvents")).hasSize(2);
        JsonNode exec = response.get("recentEvents").get(0);
        assertThat(exec.get("eventType").asString()).isEqualTo("UNLOCK_EXEC");
        assertThat(exec.get("content").get("deviceNonce").isNull()).isFalse();
        assertThat(response.get("recentEvents").get(1).toString())
                .isEqualTo(new String(unlockResult.getPayload(), StandardCharsets.UTF_8));
        assertThat(app.attempt(RENTAL)).usingRecursiveComparison().isEqualTo(before);
    }

    @Test
    @DisplayName("F-SIM-07 A2 rental이 확인해 지운 해제 사건은 난수를 비우고, 그 뒤 재부팅했으면 경과 시간도 비운다")
    void rebuildsAcknowledgedEvents() {
        JsonNode original = TestRental.json(app.rent(RENTAL).getUnlockResult());
        app.devices().jdbc().sql("DELETE FROM pending_event").update();

        JsonNode rebuilt = TestRental.json(app.sendToken("RENT", RENTAL, 2).getDeviceResponse())
                .get("recentEvents");

        assertThat(rebuilt).hasSize(2);
        assertThat(rebuilt.get(0).get("eventSeq").asLong()).isEqualTo(1);
        JsonNode result = rebuilt.get(1);
        for (String same : List.of("eventSeq", "eventType", "rentalId", "requestId", "bootNo", "elapsedMs")) {
            assertThat(result.get(same)).as(same).isEqualTo(original.get(same));
        }
        assertThat(result.get("content").get("result").asString()).isEqualTo("OPEN_CONFIRMED");
        assertThat(result.get("content").get("deviceNonce").isNull()).isTrue();

        app.devices()
                .jdbc()
                .sql("UPDATE virtual_device SET boot_no = boot_no + 1, booted_at = ?")
                .param(START.plusHours(2))
                .update();
        JsonNode afterReboot = TestRental.json(app.sendToken("RENT", RENTAL, 3).getDeviceResponse())
                .get("recentEvents");
        assertThat(afterReboot.get(1).get("bootNo").asLong()).isEqualTo(1);
        assertThat(afterReboot.get(1).get("elapsedMs").isNull()).isTrue();
    }

    @Test
    @DisplayName("F-SIM-07 A2 rental이 해제 실행만 확인했으면 실행은 남은 기록으로, 결과는 원문으로 담고 센서 오류도 그대로 알린다")
    void mixesAcknowledgedAndPending() {
        app.devices().turnOn("DEVICE", deviceId, "UNLOCK_SENSOR_ERROR");
        app.rent(RENTAL);
        app.devices()
                .jdbc()
                .sql("DELETE FROM pending_event WHERE event_seq = 1")
                .update();

        JsonNode events = TestRental.json(app.sendToken("RENT", RENTAL, 2).getDeviceResponse())
                .get("recentEvents");

        assertThat(events).hasSize(2);
        assertThat(events.get(0).get("eventType").asString()).isEqualTo("UNLOCK_EXEC");
        assertThat(events.get(0).get("content").get("deviceNonce").isNull()).isTrue();
        assertThat(events.get(1).get("content").get("deviceNonce").isNull()).isFalse();
        assertThat(events.get(1).get("content").get("result").asString()).isEqualTo("SENSOR_ERROR");

        app.devices().jdbc().sql("DELETE FROM pending_event").update();
        JsonNode rebuilt = TestRental.json(app.sendToken("RENT", RENTAL, 3).getDeviceResponse())
                .get("recentEvents");
        assertThat(rebuilt.get(1).get("content").get("result").asString()).isEqualTo("SENSOR_ERROR");
    }

    @Test
    @DisplayName("F-SIM-07 5단계 D-SIM-39 이전 대여의 사건은 응답에 평문으로 담지 않고 봉인된 사건 기록으로만 준다")
    void sealsOtherRentalEvents() {
        app.fillPending(deviceId, RENTAL, 3);

        RespondToPermitTokenResult result = app.sendToken("RENT", NEXT_RENTAL, 1);

        assertThat(TestRental.json(result.getDeviceResponse()).get("recentEvents"))
                .isEmpty();
        assertThat(new String(result.getDeviceResponse().getPayload(), StandardCharsets.UTF_8))
                .doesNotContain(RENTAL);
        assertThat(new String(result.getSealedRecords().getPayload(), StandardCharsets.ISO_8859_1))
                .doesNotContain(RENTAL);
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), result.getSealedRecords()))
                .isTrue();
        assertThat(TestRental.openRecords(result.getSealedRecords(), BIKE))
                .extracting(event -> TestRental.json(event).get("eventSeq").asInt())
                .containsExactly(1, 2, 3);
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L, 3L);
    }

    @ParameterizedTest
    @CsvSource({
        "serverKeyId, rnt-001-sign-202612-v2",
        "bikeNo, 001-000124",
        "purpose, SESSION_END",
        "requestId, ''",
        "formatVersion, 2",
        "issueNo, 0"
    })
    @DisplayName("F-SIM-07 E1 모르는 키 ID, 다른 식별번호, 모르는 용도나 형식이면 응답 없음이고 난수를 내지 않는다")
    void ignoresWrongToken(String field, String value) {
        Map<String, Object> token = token();
        token.put(field, token.get(field) instanceof Integer ? (Object) Integer.valueOf(value) : value);

        assertNoResponse(respondToPermitToken.execute(app.candidate(), TestRental.sign(token)));
    }

    @Test
    @DisplayName("F-SIM-07 E1 서버 서명이 틀리거나 JSON이 아니거나 다른 지자체의 키면 응답 없음이다")
    void ignoresWrongSignature() {
        SignedValue token = TestRental.token("RENT", BIKE, RENTAL, 1);
        byte[] signature = token.getSignature();
        signature[0] ^= 1;
        assertNoResponse(respondToPermitToken.execute(
                app.candidate(),
                SignedValue.decode(token.encodedPayload(), Base64.getEncoder().encodeToString(signature))));

        assertNoResponse(respondToPermitToken.execute(app.candidate(), SignedValue.decode("AAAA", "AAAA")));

        // 키 ID와 서명이 맞아도 자기 지자체에 등록된 키가 아니면 쓰지 않는다(D-SIM-29)
        app.devices().jdbc().sql("UPDATE server_key SET tenant_id = '002'").update();
        assertNoResponse(respondToPermitToken.execute(app.candidate(), TestRental.token("RENT", BIKE, RENTAL, 1)));
    }

    @Test
    @DisplayName("F-SIM-07 E2 BLE 응답 없음 재현이면 응답 없음이고 난수를 내지 않는다")
    void doesNotAnswerWhenBleIsDown() {
        app.devices().turnOn("DEVICE", deviceId, "BLE_NO_RESPONSE");

        assertNoResponse(app.sendToken("RENT", RENTAL, 1));
    }

    @Test
    @DisplayName("F-SIM-07 R-SIM-01 없는 후보나 식별번호를 뗀 가상 단말이면 응답 없음이다")
    void ignoresUnknownCandidate() {
        String candidateId = app.candidate();
        SignedValue token = TestRental.token("RENT", BIKE, RENTAL, 1);

        assertNoResponse(respondToPermitToken.execute("c_unknown", token));

        TestKeys other = TestKeys.create();
        app.devices().load(other);
        app.devices().changeBike(BIKE, 2, other);
        assertNoResponse(respondToPermitToken.execute(candidateId, token));
    }

    @Test
    @DisplayName("F-SIM-07 E3 D-SIM-25 서명 불일치 재현이면 단말 응답만 다른 키로 서명하고 봉인된 사건 기록은 원래 키로 서명한다")
    void signsWithOtherKey() {
        app.fillPending(deviceId, RENTAL, 1);
        app.devices().turnOn("DEVICE", deviceId, "SIGNATURE_MISMATCH");

        RespondToPermitTokenResult result = app.sendToken("RENT", NEXT_RENTAL, 1);

        assertThat(result.getResult()).isEqualTo(Outcome.OK);
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), result.getDeviceResponse()))
                .isFalse();
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), result.getSealedRecords()))
                .isTrue();
    }

    @Test
    @DisplayName("F-SIM-07 E3 D-SIM-40 가짜 후보는 다른 키로 서명하고, 진짜 단말이 낸 난수와 미전송 사건을 건드리지 않는다")
    void fakeCandidateLeavesDeviceUntouched() {
        app.fillPending(deviceId, NEXT_RENTAL, 1);
        app.devices().turnOn("DEVICE", deviceId, "FAKE_CANDIDATE");
        app.respondToRent(RENTAL);
        Map<String, Object> before = app.attempt(RENTAL);
        String fake = app.fakeCandidate();
        SignedValue token = TestRental.token("RENT", BIKE, RENTAL, 1);

        RespondToPermitTokenResult result = respondToPermitToken.execute(fake, token);

        assertThat(result.getResult()).isEqualTo(Outcome.OK);
        assertThat(result.getSealedRecords()).isNull();
        assertThat(bytes(TestRental.json(result.getDeviceResponse()), "deviceNonce"))
                .hasSize(16);
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), result.getDeviceResponse()))
                .isFalse();
        assertThat(app.attempt(RENTAL)).usingRecursiveComparison().isEqualTo(before);

        app.devices().jdbc().sql("DELETE FROM anomaly_setting").update();
        assertThat(respondToPermitToken.execute(fake, token).getResult()).isEqualTo(Outcome.NO_RESPONSE);
    }

    private void assertNoResponse(RespondToPermitTokenResult result) {
        assertThat(result.getResult()).isEqualTo(Outcome.NO_RESPONSE);
        assertThat(result.getDeviceResponse()).isNull();
        assertThat(result.getSealedRecords()).isNull();
        assertThat(app.devices().count("unlock_attempt")).isZero();
    }

    private static Map<String, Object> token() {
        Map<String, Object> token = new LinkedHashMap<>();
        token.put("formatVersion", 1);
        token.put("purpose", "RENT");
        token.put("bikeNo", BIKE);
        token.put("requestId", RENTAL);
        token.put("issueNo", 1);
        token.put("serverKeyId", TestRental.SIGN_KEY_ID);
        return token;
    }

    private static byte[] bytes(JsonNode node, String name) {
        return Base64.getDecoder().decode(node.get(name).asString());
    }
}
