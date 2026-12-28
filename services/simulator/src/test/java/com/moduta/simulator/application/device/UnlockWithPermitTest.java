package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.BIKE;
import static com.moduta.simulator.application.device.AppFixture.NEXT_RENTAL;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.AppFixture.TEMP_UNLOCK_REQUEST;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult.Outcome;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestKeys;
import com.moduta.simulator.domain.device.TestRental;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import tools.jackson.databind.JsonNode;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class UnlockWithPermitTest {

    private static final OffsetDateTime NOW = START.plusHours(2);

    @Autowired
    UnlockWithPermit unlockWithPermit;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private String deviceId;

    @BeforeEach
    void createDevice() {
        clock.moveTo(START.toZonedDateTime());
        deviceId = app.createDevice();
        clock.moveTo(NOW.toZonedDateTime());
    }

    @Test
    @DisplayName("F-SIM-08 허가값을 확인하고 잠금을 열며 새 세션과 사건 두 건을 남기고 서명한 해제 결과를 준다")
    void unlocks() {
        SignedValue response = app.respondToRent(RENTAL);
        clock.moveTo(NOW.plusSeconds(3).toZonedDateTime());

        UnlockWithPermitResult result = app.sendPermit(TestRental.permit(response, RENTAL, 0));

        assertThat(result.getResult()).isEqualTo(Outcome.OK);
        assertThat(result.getNotExecutedProof()).isNull();
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), result.getUnlockResult()))
                .isTrue();
        String nonce = TestRental.json(response).get("deviceNonce").asString();
        assertThat(TestRental.json(result.getUnlockResult()).toString())
                .isEqualTo("""
                {"eventSeq":2,"eventType":"UNLOCK_RESULT","rentalId":"%s","requestId":"%s","bootNo":1,\
                "elapsedMs":7203000,"content":{"purpose":"RENT","result":"OPEN_CONFIRMED","deviceNonce":"%s"}}\
                """.formatted(RENTAL, RENTAL, nonce));

        Map<String, Object> device = app.devices().device(deviceId);
        assertThat(device).containsEntry("lock_state", "OPEN").containsEntry("last_event_seq", 2L);
        assertThat(time(device, "next_event_send_at")).isEqualTo(NOW.plusSeconds(63));
        List<SignedValue> events = app.pendingEvents();
        assertThat(events).hasSize(2);
        assertThat(TestRental.json(events.getFirst()).get("eventType").asString())
                .isEqualTo("UNLOCK_EXEC");
        assertThat(events.getLast().encodedPayload())
                .isEqualTo(result.getUnlockResult().encodedPayload());
        assertThat(app.attempt(RENTAL))
                .containsEntry("status", "EXECUTED")
                .containsEntry("rental_id", RENTAL)
                .containsEntry("exec_event_seq", 1L)
                .containsEntry("result_event_seq", 2L)
                .containsEntry("result", "OPEN_CONFIRMED")
                .containsEntry("nonce", null)
                .containsEntry("ephemeral_private_key_enc", null);
        Map<String, Object> session = app.session(deviceId);
        assertThat(session).containsEntry("rental_id", RENTAL).containsEntry("request_id", RENTAL);
        assertThat(time(session, "expires_at")).isEqualTo(NOW.plusSeconds(3 + TestRental.VALID_SECONDS));
        assertThat(new String((byte[]) session.get("session_key_enc"), StandardCharsets.ISO_8859_1))
                .as("세션 키는 암호화해 저장한다")
                .doesNotContain(new String(TestRental.SESSION_KEY, StandardCharsets.ISO_8859_1));
    }

    @Test
    @DisplayName("F-SIM-08 3단계 허가값의 확인 순번까지 미전송 사건을 지우고, 순번이 커도 방금 만든 사건은 지우지 않는다")
    void acknowledgesPreviousEvents() {
        app.fillPending(deviceId, NEXT_RENTAL, 3);
        app.sendPermit(TestRental.permit(app.respondToRent(RENTAL), RENTAL, 2));
        assertThat(app.pendingSeqs()).containsExactly(3L, 4L, 5L);

        app.sendPermit(TestRental.permit(app.respondToRent(NEXT_RENTAL), NEXT_RENTAL, 99));
        assertThat(app.pendingSeqs()).containsExactly(6L, 7L);
        assertThat(app.devices().device(deviceId)).containsEntry("acked_seq", 5L);
    }

    @Test
    @DisplayName("F-SIM-08 Rent F-RNT-04 A1-4 임시잠금 해제 승인이면 이전 세션을 새 세션으로 바꾸고 그 요청 번호를 남긴다")
    void replacesSession() {
        app.rent(RENTAL);
        app.lock(deviceId);

        UnlockWithPermitResult result = app.sendPermit(TestRental.permit(
                app.sendToken("TEMP_UNLOCK", TEMP_UNLOCK_REQUEST, 1).getDeviceResponse(), RENTAL, 0));

        assertThat(result.getResult()).isEqualTo(Outcome.OK);
        assertThat(TestRental.json(result.getUnlockResult())
                        .get("content")
                        .get("purpose")
                        .asString())
                .isEqualTo("TEMP_UNLOCK");
        assertThat(app.devices().count("device_session")).isOne();
        assertThat(app.session(deviceId))
                .containsEntry("rental_id", RENTAL)
                .containsEntry("request_id", TEMP_UNLOCK_REQUEST);
        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "OPEN");
    }

    @ParameterizedTest
    @CsvSource({
        "bikeNo, 001-000124",
        "purpose, TEMP_UNLOCK",
        "purpose, STATUS_CHECK",
        "serverKeyId, rnt-001-sign-202612-v2",
        "rentalId, ''",
        "sessionValidSeconds, 0",
        "ackSeq, -1"
    })
    @DisplayName("F-SIM-08 E1 식별번호, 용도, 서명 키, 형식이 맞지 않으면 풀지 않고 거절한다")
    void rejectsWrongPermit(String field, String value) {
        Map<String, Object> permit = permitFields(RENTAL);
        permit.put(field, permit.get(field) instanceof Number ? (Object) Integer.valueOf(value) : value);

        assertNotUnlocked(app.sendPermit(TestRental.sign(permit)), Outcome.REJECTED);
    }

    @Test
    @DisplayName("F-SIM-08 E1 서버 서명이 맞지 않으면 풀지 않고 거절한다")
    void rejectsWrongSignature() {
        SignedValue permit = TestRental.permit(app.respondToRent(RENTAL), RENTAL, 0);
        byte[] payload = permit.getPayload();
        payload[payload.length - 2] ^= 1;

        assertNotUnlocked(
                app.sendPermit(
                        SignedValue.decode(Base64.getEncoder().encodeToString(payload), permit.encodedSignature())),
                Outcome.REJECTED);
    }

    @Test
    @DisplayName("F-SIM-08 E2 난수를 낸 지 10초가 되기 전까지만 열고, 10초가 되면 허가값의 서명을 담은 미실행 증명을 원래 키로 서명해 준다")
    void provesNotExecuted() {
        app.fillPending(deviceId, NEXT_RENTAL, 1);
        SignedValue permit = TestRental.permit(app.respondToRent(RENTAL), RENTAL, 1);
        app.devices().turnOn("DEVICE", deviceId, "SIGNATURE_MISMATCH");
        clock.moveTo(NOW.plusSeconds(10).toZonedDateTime());

        UnlockWithPermitResult late = app.sendPermit(permit);

        SignedValue proof = late.getNotExecutedProof();
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), proof)).isTrue();
        JsonNode body = TestRental.json(proof);
        assertThat(body.get("purpose").asString()).isEqualTo("RENT");
        assertThat(body.get("bikeNo").asString()).isEqualTo(BIKE);
        assertThat(body.get("requestId").asString()).isEqualTo(RENTAL);
        assertThat(body.get("deviceNonce")).isEqualTo(TestRental.json(permit).get("deviceNonce"));
        assertThat(body.get("permitRef").asString()).isEqualTo(permit.encodedSignature());
        assertThat(late.getResult()).isEqualTo(Outcome.NOT_EXECUTED);
        assertThat(app.pendingSeqs()).as("풀지 않으면 확인 순번도 반영하지 않는다(D-SIM-40)").containsExactly(1L);
        assertThat(app.attempt(RENTAL)).containsEntry("status", "ISSUED");
        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "LOCKED");

        clock.moveTo(NOW.plusSeconds(10).minusNanos(1000).toZonedDateTime());
        assertThat(app.sendPermit(permit).getResult()).isEqualTo(Outcome.OK);
    }

    @Test
    @DisplayName("F-SIM-08 E2 낸 적 없는 난수나 새 난수로 바뀐 이전 난수면 증명 없이 거절한다")
    void rejectsUnknownNonce() {
        SignedValue old = TestRental.permit(app.respondToRent(RENTAL), RENTAL, 0);
        app.sendToken("RENT", RENTAL, 2);
        assertNotUnlocked(app.sendPermit(old), Outcome.REJECTED);

        clock.moveTo(NOW.plusMinutes(1).toZonedDateTime());
        assertNotUnlocked(app.sendPermit(old), Outcome.REJECTED);

        app.devices().jdbc().sql("DELETE FROM unlock_attempt").update();
        assertNotUnlocked(app.sendPermit(old), Outcome.REJECTED);
    }

    @Test
    @DisplayName("F-SIM-08 E2 F-SIM-07 3단계 재부팅으로 버린 난수면 증명 없이 거절하고, 같은 요청으로 새 난수를 받아 열 수 있다")
    void rejectsDiscardedNonce() {
        SignedValue old = TestRental.permit(app.respondToRent(RENTAL), RENTAL, 0);
        app.discardNonce();
        assertNotUnlocked(app.sendPermit(old), Outcome.REJECTED);

        SignedValue response = app.sendToken("RENT", RENTAL, 2).getDeviceResponse();
        assertThat(app.sendPermit(TestRental.permit(response, RENTAL, 0)).getResult())
                .isEqualTo(Outcome.OK);
    }

    @Test
    @DisplayName("R-SIM-02 세션 키와 단말 개인키는 앱에 주는 값과 로그에 나오지 않는다")
    void doesNotExposeSecrets(CapturedOutput output) {
        TestKeys keys = TestKeys.create();
        app.devices().load(keys);
        app.devices().changeBike(BIKE, 2, keys);
        String sessionKey = Base64.getEncoder().encodeToString(TestRental.SESSION_KEY);

        SignedValue response = app.respondToRent(RENTAL);
        Map<String, Object> wrong = TestRental.permitFields(response, RENTAL, 0, TestRental.SESSION_KEY);
        wrong.put("sessionKeyEnc", sessionKey);
        assertThat(app.sendPermit(TestRental.sign(wrong)).getResult()).isEqualTo(Outcome.REJECTED);
        SignedValue unlockResult =
                app.sendPermit(TestRental.permit(response, RENTAL, 0)).getUnlockResult();

        assertThat(TestRental.json(response).toString() + TestRental.json(unlockResult) + output.getAll())
                .doesNotContain(sessionKey)
                .doesNotContain(keys.privateKey());
    }

    @Test
    @DisplayName("F-SIM-08 E3 BLE 응답 없음 재현이거나 가짜 후보에 보낸 허가값이면 응답 없음이다")
    void doesNotAnswer() {
        SignedValue permit = TestRental.permit(app.respondToRent(RENTAL), RENTAL, 0);
        app.devices().turnOn("DEVICE", deviceId, "FAKE_CANDIDATE");
        assertNotUnlocked(unlockWithPermit.execute(app.fakeCandidate(), permit), Outcome.NO_RESPONSE);

        app.devices().turnOn("DEVICE", deviceId, "BLE_NO_RESPONSE");
        assertNotUnlocked(app.sendPermit(permit), Outcome.NO_RESPONSE);
    }

    @Test
    @DisplayName("F-SIM-08 E4 해제 안 됨 재현이면 이전 세션과 미전송 사건을 그대로 두고 응답 없음이다")
    void leavesStateWhenBlocked() {
        app.rent(RENTAL);
        app.lock(deviceId);
        Map<String, Object> session = app.session(deviceId);
        Map<String, Object> device = app.devices().device(deviceId);
        SignedValue permit = TestRental.permit(
                app.sendToken("TEMP_UNLOCK", TEMP_UNLOCK_REQUEST, 1).getDeviceResponse(), RENTAL, 2);
        app.devices().turnOn("DEVICE", deviceId, "UNLOCK_BLOCKED");

        UnlockWithPermitResult result = app.sendPermit(permit);

        assertThat(result.getResult()).isEqualTo(Outcome.NO_RESPONSE);
        assertThat(app.session(deviceId)).usingRecursiveComparison().isEqualTo(session);
        assertThat(app.devices().device(deviceId)).usingRecursiveComparison().isEqualTo(device);
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
        assertThat(app.attempt(TEMP_UNLOCK_REQUEST)).containsEntry("status", "ISSUED");
    }

    @Test
    @DisplayName("F-SIM-08 E5 해제 센서 오류 재현이면 잠금은 열리고 해제 결과를 센서 오류로 남긴다")
    void reportsSensorError() {
        app.devices().turnOn("DEVICE", deviceId, "UNLOCK_SENSOR_ERROR");

        UnlockWithPermitResult result = app.rent(RENTAL);

        assertThat(result.getResult()).isEqualTo(Outcome.OK);
        assertThat(TestRental.json(result.getUnlockResult())
                        .get("content")
                        .get("result")
                        .asString())
                .isEqualTo("SENSOR_ERROR");
        assertThat(app.attempt(RENTAL)).containsEntry("result", "SENSOR_ERROR");
        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "OPEN");
    }

    @Test
    @DisplayName("F-SIM-08 E6 D-SIM-26 이미 실행한 허가값이 다시 오면 10초가 지난 뒤에도 거절하고 저장한 결과를 주지 않는다")
    void rejectsExecutedPermit() {
        SignedValue permit = TestRental.permit(app.respondToRent(RENTAL), RENTAL, 0);
        app.sendPermit(permit);
        app.lock(deviceId);
        Map<String, Object> before = app.devices().device(deviceId);

        for (int seconds : new int[] {1, 11}) {
            clock.moveTo(NOW.plusSeconds(seconds).toZonedDateTime());
            UnlockWithPermitResult again = app.sendPermit(permit);
            assertThat(again.getResult()).isEqualTo(Outcome.REJECTED);
            assertThat(again.getUnlockResult()).isNull();
            assertThat(again.getNotExecutedProof()).isNull();
        }
        assertThat(app.devices().device(deviceId)).usingRecursiveComparison().isEqualTo(before);
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
    }

    @Test
    @DisplayName("F-SIM-08 E7 D-SIM-30 세션 키를 풀 수 없으면 난수와 임시 키를 그대로 두고 거절하며, 바른 허가값은 다시 받는다")
    void keepsNonceWhenKeyIsUnreadable() {
        SignedValue response = app.respondToRent(RENTAL);
        Map<String, Object> permit = TestRental.permitFields(response, RENTAL, 0, TestRental.SESSION_KEY);
        permit.put("sessionKeyEnc", Base64.getEncoder().encodeToString(new byte[80]));
        Map<String, Object> before = app.attempt(RENTAL);

        assertNotUnlocked(app.sendPermit(TestRental.sign(permit)), Outcome.REJECTED);

        assertThat(app.attempt(RENTAL)).usingRecursiveComparison().isEqualTo(before);
        assertThat(app.sendPermit(TestRental.permit(response, RENTAL, 0)).getResult())
                .isEqualTo(Outcome.OK);
    }

    @Test
    @DisplayName("F-SIM-08 5단계 사건을 저장하지 못하면 잠금, 난수, 세션이 모두 이전 그대로다")
    void rollsBackTogether() {
        SignedValue permit = TestRental.permit(app.respondToRent(RENTAL), RENTAL, 0);
        app.devices().addPendingEvent(deviceId);

        assertThatExceptionOfType(DuplicateKeyException.class).isThrownBy(() -> app.sendPermit(permit));

        assertThat(app.devices().device(deviceId))
                .containsEntry("lock_state", "LOCKED")
                .containsEntry("last_event_seq", 0L);
        assertThat(app.attempt(RENTAL)).containsEntry("status", "ISSUED");
        assertThat(app.devices().count("device_session")).isZero();
        assertThat(app.pendingSeqs()).containsExactly(1L);
    }

    @Test
    @DisplayName("F-SIM-08 R-SIM-06 D-SIM-25 서명 불일치 재현이면 앱에 준 해제 결과와 저장한 사건이 모두 같은 다른 서명이다")
    void signsEventsWithOtherKey() {
        app.devices().turnOn("DEVICE", deviceId, "SIGNATURE_MISMATCH");

        SignedValue unlockResult = app.rent(RENTAL).getUnlockResult();

        assertThat(app.pendingEvents())
                .hasSize(2)
                .noneMatch(event -> TestRental.isSignedBy(app.publicKey(deviceId), event));
        assertThat(app.pendingEvents().getLast().encodedSignature()).isEqualTo(unlockResult.encodedSignature());
    }

    private Map<String, Object> permitFields(String rentalId) {
        return TestRental.permitFields(app.respondToRent(rentalId), rentalId, 0, TestRental.SESSION_KEY);
    }

    private void assertNotUnlocked(UnlockWithPermitResult result, Outcome expected) {
        assertThat(result.getResult()).isEqualTo(expected);
        assertThat(result.getUnlockResult()).isNull();
        assertThat(result.getNotExecutedProof()).isNull();
        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "LOCKED");
        assertThat(app.devices().count("device_session")).isZero();
        assertThat(app.devices().count("pending_event")).isZero();
    }

    private static OffsetDateTime time(Map<String, Object> row, String column) {
        return ((Timestamp) row.get(column)).toInstant().atOffset(START.getOffset());
    }
}
