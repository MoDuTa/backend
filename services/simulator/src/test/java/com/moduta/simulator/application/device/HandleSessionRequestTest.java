package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.NEXT_RENTAL;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.AppFixture.TEMP_UNLOCK_REQUEST;
import static com.moduta.simulator.application.device.AppFixture.proof;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static com.moduta.simulator.domain.device.SessionRequestType.LOCK_RESULT;
import static com.moduta.simulator.domain.device.SessionRequestType.SESSION_END;
import static com.moduta.simulator.domain.device.SessionRequestType.TEMP_UNLOCK;
import static com.moduta.simulator.domain.device.TestRental.SESSION_KEY;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult.EvidenceKind;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult.Outcome;
import com.moduta.simulator.domain.device.DeviceSamples;
import com.moduta.simulator.domain.device.SessionProof;
import com.moduta.simulator.domain.device.SessionRequestType;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
import java.time.OffsetDateTime;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class HandleSessionRequestTest {

    private static final OffsetDateTime RENTED_AT = START.plusHours(1);
    private static final byte[] NEXT_SESSION_KEY = TestRental.sequence(100);

    @Autowired
    HandleSessionRequest handleSessionRequest;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private String deviceId;

    @BeforeEach
    void rentAndLockTemporarily() {
        clock.moveTo(START.toZonedDateTime());
        deviceId = app.createDevice();
        clock.moveTo(RENTED_AT.toZonedDateTime());
        app.rent(RENTAL);
        app.lock(deviceId);
        clock.moveTo(RENTED_AT.plusMinutes(20).toZonedDateTime());
    }

    @Test
    @DisplayName("F-SIM-09 세션 키로 만든 증명을 확인하고 잠금을 열며 서명한 임시잠금 해제 사건을 준다")
    void unlocksTemporarily() {
        HandleSessionRequestResult result = request(TEMP_UNLOCK, 1);

        assertThat(result.getResult()).isEqualTo(Outcome.OK);
        assertThat(result.getEvidenceType()).isEqualTo(TEMP_UNLOCK);
        assertThat(result.getEvidenceKind()).isEqualTo(EvidenceKind.EVENT);
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), result.getEvidence()))
                .isTrue();
        assertThat(TestRental.json(result.getEvidence()).toString()).isEqualTo("""
                {"eventSeq":3,"eventType":"TEMP_UNLOCK","rentalId":"%s","requestId":null,"bootNo":1,\
                "elapsedMs":4800000,"content":{"result":"OPEN_CONFIRMED"}}""".formatted(RENTAL));
        assertThat(app.devices().device(deviceId))
                .containsEntry("lock_state", "OPEN")
                .containsEntry("last_event_seq", 3L);
        assertThat(app.pendingEvents().getLast().encodedPayload())
                .isEqualTo(result.getEvidence().encodedPayload());
        assertThat(app.session(deviceId)).containsEntry("rental_id", RENTAL);
        assertThat(app.devices().count("session_request")).isOne();
    }

    @Test
    @DisplayName("F-SIM-09 A1 D-SIM-28 세션을 버리고 세션 종료 사건 하나만 담은 단말 응답을 증거로 준다")
    void endsSession() {
        HandleSessionRequestResult result = request(SESSION_END, 1);

        assertThat(result.getResult()).isEqualTo(Outcome.OK);
        assertThat(result.getEvidenceType()).isEqualTo(SESSION_END);
        assertThat(result.getEvidenceKind()).isEqualTo(EvidenceKind.DEVICE_RESPONSE);
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), result.getEvidence()))
                .isTrue();
        JsonNode response = TestRental.json(result.getEvidence());
        assertThat(response.get("purpose").asString()).isEqualTo("SESSION_END");
        assertThat(response.get("requestId").asString()).isEqualTo(RENTAL);
        assertThat(response.has("issueNo")).isFalse();
        assertThat(response.has("deviceNonce")).isFalse();
        assertThat(response.has("ephemeralPublicKey")).isFalse();
        assertThat(response.get("lockState").asString()).isEqualTo("LOCKED");
        assertThat(response.get("hasSession").asBoolean()).isFalse();
        assertThat(response.get("recentEvents")).hasSize(1);
        assertThat(response.get("recentEvents").get(0).toString()).isEqualTo("""
                {"eventSeq":3,"eventType":"SESSION_END","rentalId":"%s","requestId":null,"bootNo":1,\
                "elapsedMs":4800000,"content":{"reason":"APP_REQUEST"}}""".formatted(RENTAL));
        assertThat(TestRental.json(app.pendingEvents().getLast()))
                .isEqualTo(response.get("recentEvents").get(0));
        assertThat(app.devices().count("device_session")).isZero();
        assertThat(request(TEMP_UNLOCK, 2).getResult()).isEqualTo(Outcome.NO_SESSION);
    }

    @Test
    @DisplayName("F-SIM-09 A1 D-SIM-28 임시잠금 해제 승인으로 만든 세션이면 그 요청 번호를 담고, 열린 채로도 끝낸다")
    void endsSessionOfTempUnlock() {
        app.sendPermit(TestRental.permit(
                app.sendToken("TEMP_UNLOCK", TEMP_UNLOCK_REQUEST, 1).getDeviceResponse(), RENTAL, 0));

        JsonNode response = TestRental.json(request(SESSION_END, 1).getEvidence());

        assertThat(response.get("requestId").asString()).isEqualTo(TEMP_UNLOCK_REQUEST);
        assertThat(response.get("lockState").asString()).isEqualTo("OPEN");
    }

    @Test
    @DisplayName("F-SIM-09 A2 D-SIM-12 잠글 때 버린 세션의 키로만 마지막 잠금 결과를 주고 기록하지 않는다")
    void givesLockResult() {
        SignedValue lockResult = DeviceSamples.signed("event.UNLOCK_RESULT");
        app.lockWithSession(deviceId, lockResult);

        for (int again = 0; again < 2; again++) {
            HandleSessionRequestResult result = request(LOCK_RESULT, 1);
            assertThat(result.getResult()).isEqualTo(Outcome.OK);
            assertThat(result.getEvidenceType()).isEqualTo(LOCK_RESULT);
            assertThat(result.getEvidenceKind()).isEqualTo(EvidenceKind.EVENT);
            assertThat(result.getEvidence().encodedSignature()).isEqualTo(lockResult.encodedSignature());
        }
        assertThat(app.devices().count("session_request")).isZero();
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
        assertThat(app.request(LOCK_RESULT, RENTAL, proof(NEXT_SESSION_KEY, LOCK_RESULT, RENTAL, 1))
                        .getResult())
                .isEqualTo(Outcome.REJECTED);
        assertThat(app.request(LOCK_RESULT, NEXT_RENTAL, proof(SESSION_KEY, LOCK_RESULT, NEXT_RENTAL, 1))
                        .getResult())
                .isEqualTo(Outcome.REJECTED);
        assertThat(request(TEMP_UNLOCK, 2).getResult())
                .as("잠금 결과의 키로는 해제하지 못한다")
                .isEqualTo(Outcome.NO_SESSION);
    }

    @Test
    @DisplayName("F-SIM-09 A2 E3 잠근 적이 없거나 지금 세션의 키로 만든 증명이면 잠금 결과를 주지 않는다")
    void rejectsLockResultOfCurrentSession() {
        assertThat(request(LOCK_RESULT, 1).getResult()).isEqualTo(Outcome.REJECTED);
    }

    @ParameterizedTest
    @EnumSource(
            value = SessionRequestType.class,
            names = {"TEMP_UNLOCK", "SESSION_END"})
    @DisplayName("F-SIM-09 A3 D-SIM-27 같은 요청 증명이 다시 오면 세션이 끝나거나 만료된 뒤에도 실행 없이 처음 증거를 준다")
    void repeatsFirstEvidence(SessionRequestType type) {
        SignedValue first = request(type, 1).getEvidence();
        app.lock(deviceId);

        SignedValue again = request(type, 1).getEvidence();
        clock.moveTo(RENTED_AT.plusHours(5).toZonedDateTime());
        SignedValue afterExpiry = request(type, 1).getEvidence();
        app.devices().jdbc().sql("DELETE FROM device_session").update();
        SignedValue afterEnd = request(type, 1).getEvidence();

        assertThat(again.encodedSignature()).isEqualTo(first.encodedSignature());
        assertThat(afterExpiry.encodedPayload()).isEqualTo(first.encodedPayload());
        assertThat(afterEnd.encodedSignature()).isEqualTo(first.encodedSignature());
        assertThat(app.devices().device(deviceId))
                .containsEntry("lock_state", "LOCKED")
                .containsEntry("last_event_seq", 3L);
    }

    @Test
    @DisplayName("F-SIM-09 E1 세션이 없거나 재부팅으로 세션 키를 버렸으면 세션 없음이다")
    void answersNoSession() {
        app.devices()
                .jdbc()
                .sql("UPDATE device_session SET session_key_enc = NULL")
                .update();
        assertNotExecuted(request(TEMP_UNLOCK, 1), Outcome.NO_SESSION);
        assertNotExecuted(request(SESSION_END, 2), Outcome.NO_SESSION);

        app.devices().jdbc().sql("DELETE FROM device_session").update();
        assertNotExecuted(request(TEMP_UNLOCK, 1), Outcome.NO_SESSION);
        assertNotExecuted(request(SESSION_END, 2), Outcome.NO_SESSION);
    }

    @Test
    @DisplayName("F-SIM-09 E2 세션 유효 시간이 지나면 해제와 종료를 거부하고 세션은 남긴다. 끝나는 시각까지는 받는다")
    void answersExpired() {
        OffsetDateTime expiresAt = RENTED_AT.plusSeconds(TestRental.VALID_SECONDS);
        clock.moveTo(expiresAt.plusNanos(1000).toZonedDateTime());
        assertNotExecuted(request(TEMP_UNLOCK, 1), Outcome.SESSION_EXPIRED);
        assertNotExecuted(request(SESSION_END, 2), Outcome.SESSION_EXPIRED);
        assertThat(app.session(deviceId)).containsEntry("rental_id", RENTAL);

        clock.moveTo(expiresAt.toZonedDateTime());
        assertThat(request(TEMP_UNLOCK, 1).getResult()).isEqualTo(Outcome.OK);
    }

    @Test
    @DisplayName("F-SIM-09 E3 다른 키, 다른 대여, 다른 요청 종류로 만든 증명이면 만료 여부를 알리지 않고 거절한다")
    void rejectsWrongProof() {
        SessionProof otherKey = proof(NEXT_SESSION_KEY, TEMP_UNLOCK, RENTAL, 1);
        assertNotExecuted(app.request(TEMP_UNLOCK, RENTAL, otherKey), Outcome.REJECTED);
        assertNotExecuted(
                app.request(TEMP_UNLOCK, NEXT_RENTAL, proof(SESSION_KEY, TEMP_UNLOCK, NEXT_RENTAL, 1)),
                Outcome.REJECTED);
        assertNotExecuted(
                app.request(TEMP_UNLOCK, RENTAL, proof(SESSION_KEY, SESSION_END, RENTAL, 1)), Outcome.REJECTED);

        clock.moveTo(RENTED_AT.plusHours(5).toZonedDateTime());
        assertNotExecuted(app.request(TEMP_UNLOCK, RENTAL, otherKey), Outcome.REJECTED);
    }

    @Test
    @DisplayName("F-SIM-09 E3 이미 기록한 난수가 다른 요청 종류나 다른 값으로 다시 오면 거절한다")
    void rejectsReusedNonce() {
        request(TEMP_UNLOCK, 1);
        app.lock(deviceId);
        Map<String, Object> before = app.devices().device(deviceId);

        assertThat(request(SESSION_END, 1).getResult()).isEqualTo(Outcome.REJECTED);
        assertThat(app.request(TEMP_UNLOCK, RENTAL, proof(NEXT_SESSION_KEY, TEMP_UNLOCK, RENTAL, 1))
                        .getResult())
                .isEqualTo(Outcome.REJECTED);
        app.recordLockResult(deviceId, DeviceSamples.signed("event.UNLOCK_RESULT"));
        assertThat(request(LOCK_RESULT, 1).getResult()).isEqualTo(Outcome.REJECTED);
        assertThat(request(LOCK_RESULT, 2).getResult()).isEqualTo(Outcome.OK);

        assertThat(app.devices().device(deviceId)).usingRecursiveComparison().isEqualTo(before);
        assertThat(app.session(deviceId)).containsEntry("rental_id", RENTAL);
    }

    @Test
    @DisplayName("F-SIM-09 E3 D-SIM-40 이미 열린 단말의 해제는 거절하고 기록하지 않아, 잠근 뒤 같은 증명으로 열 수 있다")
    void rejectsUnlockOfOpenDevice() {
        app.devices().open(deviceId);
        assertNotExecuted(request(TEMP_UNLOCK, 1), Outcome.REJECTED);

        app.lock(deviceId);
        assertThat(request(TEMP_UNLOCK, 1).getResult()).isEqualTo(Outcome.OK);
    }

    @Test
    @DisplayName("F-SIM-09 E4 BLE 응답 없음 재현이거나 가짜 후보에 온 요청이면 응답 없음이다")
    void doesNotAnswer() {
        SessionProof proof = proof(SESSION_KEY, TEMP_UNLOCK, RENTAL, 1);
        app.devices().turnOn("DEVICE", deviceId, "FAKE_CANDIDATE");
        assertNotExecuted(
                handleSessionRequest.execute(AppFixture.command(app.fakeCandidate(), TEMP_UNLOCK, RENTAL, proof)),
                Outcome.NO_RESPONSE);

        app.devices().turnOn("DEVICE", deviceId, "BLE_NO_RESPONSE");
        app.recordLockResult(deviceId, DeviceSamples.signed("event.UNLOCK_RESULT"));
        for (SessionRequestType type : SessionRequestType.values()) {
            assertNotExecuted(request(type, 1), Outcome.NO_RESPONSE);
        }
    }

    @Test
    @DisplayName("F-SIM-09 R-SIM-06 D-SIM-25 서명 불일치 재현이면 임시잠금 해제 사건과 세션 종료 증거를 다른 키로 서명한다")
    void signsWithOtherKey() {
        app.devices().turnOn("DEVICE", deviceId, "SIGNATURE_MISMATCH");

        SignedValue unlocked = request(TEMP_UNLOCK, 1).getEvidence();
        SignedValue ended = request(SESSION_END, 2).getEvidence();

        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), unlocked)).isFalse();
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), ended)).isFalse();
    }

    @Test
    @DisplayName("F-SIM-09 A2 ERD 3.7 세션을 남긴 잠금도 그 세션의 키로 마지막 잠금 결과를 준다")
    void givesLockResultWhileSessionRemains() {
        app.recordLockResult(deviceId, DeviceSamples.signed("event.UNLOCK_RESULT"));

        assertThat(request(LOCK_RESULT, 1).getResult()).isEqualTo(Outcome.OK);
        assertThat(app.session(deviceId)).containsEntry("rental_id", RENTAL);
    }

    @Test
    @DisplayName("F-SIM-09 E5 해제 센서 오류 재현이면 잠금은 열리고 임시잠금 해제 사건을 센서 오류로 남긴다")
    void reportsSensorError() {
        app.devices().turnOn("DEVICE", deviceId, "UNLOCK_SENSOR_ERROR");

        HandleSessionRequestResult result = request(TEMP_UNLOCK, 1);

        assertThat(TestRental.json(result.getEvidence())
                        .get("content")
                        .get("result")
                        .asString())
                .isEqualTo("SENSOR_ERROR");
        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "OPEN");
    }

    private HandleSessionRequestResult request(SessionRequestType type, int nonceByte) {
        return app.request(type, RENTAL, proof(SESSION_KEY, type, RENTAL, nonceByte));
    }

    private void assertNotExecuted(HandleSessionRequestResult result, Outcome expected) {
        assertThat(result.getResult()).isEqualTo(expected);
        assertThat(result.getEvidenceType()).isNull();
        assertThat(result.getEvidenceKind()).isNull();
        assertThat(result.getEvidence()).isNull();
        assertThat(app.devices().count("session_request")).isZero();
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
    }
}
