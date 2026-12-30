package com.moduta.rental.regional.application.ride;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.DeliverDeviceEvidence;
import com.moduta.rental.regional.application.device.ReceiveStatusReport;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceCommand;
import com.moduta.rental.regional.application.device.dto.EvidenceKind;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.ride.dto.ApproveTempUnlockCommand;
import com.moduta.rental.regional.application.ride.dto.ApproveTempUnlockResult;
import com.moduta.rental.regional.application.ride.dto.IssueTempUnlockTicketResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.permit.DeviceCrypto.Ephemeral;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.templock.TempUnlockReason;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-RNT-04. 09:00에 빌려 비콘이 없는 곳에서 임시잠금했다(순번 2). */
@RentTest
class TempUnlockTest {

    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    IssueTempUnlockTicket issueTempUnlockTicket;

    @Autowired
    ApproveTempUnlock approveTempUnlock;

    @Autowired
    ReceiveStatusReport receiveStatusReport;

    @Autowired
    DeliverDeviceEvidence deliverDeviceEvidence;

    @Autowired
    RentScenario rents;

    @Autowired
    RideScenario rides;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;
    String id;

    @BeforeEach
    void lockTemporarily() {
        device = rents.prepare();
        id = rides.ride(device);
        rides.send(device, rides.lockedElsewhere(2, id));
        rides.clearEvents();
        clock.advance(Duration.ofMinutes(5));
    }

    // ---- 세션 키로 해제

    @Test
    @DisplayName("F-RNT-04 4단계 세션 키로 푼 사건이 오면 바로 대여 중으로 바꾼다")
    void unlocksBySession() {
        assertThat(rides.send(device, rides.unlocked(3, id)).getAckSeq()).isEqualTo(3);

        assertUsage("RIDING", 3);
        assertThat(rides.usage()).containsEntry("rental_id", id).containsEntry("current_station_id", null);
        assertThat(rides.handlings()).containsExactly("LOCK_RESULT:APPLIED", "TEMP_UNLOCK:APPLIED");
        assertThat(rides.anomalies()).isEmpty();
    }

    @Test
    @DisplayName("부록 B.1 뒤에 다시 잠근 사건을 먼저 처리했으면 늦게 온 해제는 임시잠금을 풀지 않는다")
    void ignoresStaleUnlock() {
        TestEvent unlocked = rides.unlocked(3, id);
        rides.send(device, rides.lockedElsewhere(4, id));

        rides.send(device, unlocked);

        assertUsage("TEMP_LOCKED", 4);
        assertThat(rides.handlings())
                .containsExactly("LOCK_RESULT:APPLIED", "TEMP_UNLOCK:STALE", "LOCK_RESULT:APPLIED");
    }

    @Test
    @DisplayName("F-RNT-04 E3 해제 사건이 센서 오류면 임시잠금을 그대로 두고 이상 건을 남긴다")
    void keepsLockedOnSensorError() {
        rides.send(device, rides.unlocked(3, id).withContent("result", "SENSOR_ERROR"));

        assertUsage("TEMP_LOCKED", 2);
        assertThat(rides.anomalies()).containsExactly("SENSOR_ERROR");
    }

    @Test
    @DisplayName("F-RNT-04 E4 끝난 대여의 세션 키로 열리면 이상 건을 남기고, 끝나기 전에 푼 사건이 늦게 온 것이면 기록만 한다")
    void leavesUnlockAfterEnd() {
        TestEvent before = rides.unlocked(3, id);
        clock.advance(Duration.ofMinutes(5));
        rides.send(device, rides.locked(4, id));

        rides.send(device, before);
        assertThat(rides.anomalies()).isEmpty();

        clock.advance(Duration.ofMinutes(5));
        rides.send(device, rides.unlocked(5, id));

        assertThat(rides.usage()).containsEntry("usage_status", "IDLE");
        assertThat(rides.rental(id)).containsEntry("status", "ENDED");
        assertThat(rides.anomalies()).containsExactly("UNLOCK_AFTER_END");
        assertThat(rides.handlings())
                .containsExactly(
                        "LOCK_RESULT:APPLIED", "TEMP_UNLOCK:STALE", "LOCK_RESULT:APPLIED", "TEMP_UNLOCK:RECORDED");
    }

    // ---- 예비 경로: 시도권

    @Test
    @DisplayName("F-RNT-04 A1-1 임시잠금이면 60초 시도권과 허가 토큰을 주고, 다시 받으면 앞의 것은 무효다")
    void issuesTicket() {
        IssueTempUnlockTicketResult first = issue();
        IssueTempUnlockTicketResult second = issue();

        assertThat(second.attemptDeadlineAt()).isEqualTo(START.plusMinutes(6));
        assertThat(second.devicePublicKeys()).containsExactly(device.publicKey());
        JsonNode token = payload(second.permitToken());
        assertThat(token.get("purpose").asString()).isEqualTo("TEMP_UNLOCK");
        assertThat(token.get("bikeNo").asString()).isEqualTo(BIKE);
        assertThat(token.get("requestId").asString()).isEqualTo(second.unlockRequestId());
        assertThat(token.get("issueNo").asInt()).isEqualTo(1);
        assertThat(request(first.unlockRequestId())).containsEntry("status", "VOID");
        assertThat(request(second.unlockRequestId()))
                .containsEntry("status", "ISSUED")
                .containsEntry("reason", "NO_SESSION")
                .containsEntry("rental_id", id);
        assertRejected(
                RentalErrorCode.RNT_ATTEMPT_CLOSED,
                () -> approve(first.unlockRequestId(), response(first.unlockRequestId(), nonce(5))));
    }

    @Test
    @DisplayName("F-RNT-04 E1 임시잠금이 아니면 임시잠금 아님, 끝났으면 종료됨, 본인의 대여가 아니면 없음으로 거절한다")
    void rejectsTicket() {
        assertRejected(
                RentalErrorCode.RNT_RENTAL_NOT_FOUND,
                () -> issueTempUnlockTicket.execute(OTHER_USER, id, TempUnlockReason.KEY_LOST));
        rides.send(device, rides.unlocked(3, id));
        assertRejected(RentalErrorCode.RNT_NOT_TEMP_LOCKED, this::issue);
        rides.send(device, rides.locked(4, id));
        assertRejected(RentalErrorCode.RNT_RENTAL_ENDED, this::issue);
        assertThat(fixture.count("temp_unlock_request")).isZero();
    }

    // ---- 예비 경로: 승인

    @Test
    @DisplayName("F-RNT-04 A1-3·A1-5 허가값과 새 세션 키를 주고, 해제 결과가 오면 대여 중으로 바꾸고 세션 키를 지운다")
    void unlocksByPermit() {
        String unlockId = issue().unlockRequestId();
        Ephemeral ephemeral = Ephemeral.create();

        ApproveTempUnlockResult result = approve(
                unlockId, response(unlockId, nonce(5), body -> body.put("ephemeralPublicKey", ephemeral.publicKey())));

        assertThat(result.unlockRequestId()).isEqualTo(unlockId);
        assertThat(result.deliverBy()).isEqualTo(START.plusMinutes(5).plusSeconds(8));
        JsonNode permit = payload(result.permit());
        assertThat(permit.get("purpose").asString()).isEqualTo("TEMP_UNLOCK");
        assertThat(permit.get("rentalId").asString()).isEqualTo(id);
        assertThat(permit.get("requestId").asString()).isEqualTo(unlockId);
        assertThat(permit.get("deviceNonce").asString()).isEqualTo(nonce(5));
        // 14:00이 도난 전환 예정 시각이다
        assertThat(permit.get("sessionValidSeconds").asInt())
                .isEqualTo((int) Duration.ofHours(5).minusMinutes(5).toSeconds());
        assertThat(ephemeral.openSessionKey(
                        BIKE, unlockId, nonce(5), permit.get("sessionKeyEnc").asString()))
                .isEqualTo(result.sessionKey());
        assertThat(request(unlockId))
                .containsEntry("status", "PENDING_UNLOCK")
                .extractingByKey("session_key_enc")
                .isNotNull();
        assertUsage("TEMP_LOCKED", 2);

        rides.send(device, executed(3, unlockId), opened(4, unlockId, "OPEN_CONFIRMED"));

        assertUsage("RIDING", 4);
        assertThat(request(unlockId)).containsEntry("status", "UNLOCKED").containsEntry("session_key_enc", null);
    }

    @Test
    @DisplayName("D-RNT-171 같은 단말 난수로 다시 승인하면 같은 허가값과 세션 키를 주고 전달 기한은 처음 발급한 때부터 세며, 다른 난수면 거절한다")
    void approvesAgain() {
        String unlockId = issue().unlockRequestId();
        SignedText response = response(unlockId, nonce(5));
        ApproveTempUnlockResult first = approve(unlockId, response);
        clock.advance(Duration.ofSeconds(3));

        ApproveTempUnlockResult second = approve(unlockId, response);

        assertThat(second).isEqualTo(first);
        assertRejected(
                RentalErrorCode.RNT_DEVICE_RESPONSE_INVALID, () -> approve(unlockId, response(unlockId, nonce(6))));
    }

    @ParameterizedTest
    @CsvSource({"false,0,17700", "true,0,17700", "true,250,3600", "true,300,3600", "false,294,60"})
    @DisplayName("F-RNT-04 A1-3, D-RNT-225 세션 유효 시간은 도난 전환 예정 시각까지이고, 도난 보류 중에는 1시간보다 짧지 않다")
    void limitsSession(boolean isTheftHold, int minutesLater, int expectedSeconds) {
        fixture.jdbc()
                .sql("UPDATE rental SET is_theft_hold = ?")
                .param(isTheftHold)
                .update();
        clock.advance(Duration.ofMinutes(minutesLater));
        String unlockId = issue().unlockRequestId();

        ApproveTempUnlockResult result = approve(unlockId, response(unlockId, nonce(5)));

        assertThat(payload(result.permit()).get("sessionValidSeconds").asInt()).isEqualTo(expectedSeconds);
    }

    @Test
    @DisplayName("F-RNT-04 E8, D-RNT-225 도난 보류가 아닌데 도난 전환 예정 시각이 됐으면 전환 작업이 돌기 전이어도 풀어 주지 않는다")
    void rejectsAfterTheftConvertTime() {
        // 14:00이 도난 전환 예정 시각이다
        clock.advance(Duration.ofMinutes(295).minusSeconds(30));
        String unlockId = issue().unlockRequestId();
        SignedText response = response(unlockId, nonce(5));
        approve(unlockId, response);
        clock.advance(Duration.ofSeconds(30));

        assertRejected(RentalErrorCode.RNT_RENTAL_ENDED, () -> approve(unlockId, response));
        assertRejected(RentalErrorCode.RNT_RENTAL_ENDED, this::issue);

        assertThat(fixture.count("temp_unlock_request")).isOne();
        assertUsage("TEMP_LOCKED", 2);
    }

    @Test
    @DisplayName("D-RNT-225 도난 기준을 알 수 없으면 전환 예정 시각도 정할 수 없으므로 막지 않고 1시간을 준다")
    void limitsSessionWithoutTheftHours() {
        fixture.jdbc().sql("""
                        UPDATE rental SET policy_version = NULL, charge_unit_minutes = NULL, unit_fee = NULL,
                            grace_minutes = NULL, theft_hours = NULL
                        """).update();
        fixture.jdbc().sql("UPDATE policy_copy SET theft_hours = NULL").update();
        clock.advance(Duration.ofMinutes(400));
        String unlockId = issue().unlockRequestId();

        ApproveTempUnlockResult result = approve(unlockId, response(unlockId, nonce(5)));

        assertThat(payload(result.permit()).get("sessionValidSeconds").asInt()).isEqualTo(3_600);
    }

    @Test
    @DisplayName("F-RNT-04 E2 시도 마감이 지났으면 거절하고, 다른 사람의 요청이면 없음으로 답한다")
    void rejectsLateApproval() {
        String unlockId = issue().unlockRequestId();
        assertRejected(
                RentalErrorCode.RNT_UNLOCK_REQUEST_NOT_FOUND,
                () -> approve(OTHER_USER, unlockId, response(unlockId, nonce(5)), null));
        clock.advance(Duration.ofSeconds(60));

        assertRejected(RentalErrorCode.RNT_ATTEMPT_CLOSED, () -> approve(unlockId, response(unlockId, nonce(5))));
        assertUsage("TEMP_LOCKED", 2);
    }

    @Test
    @DisplayName("F-RNT-04 E6 쓸 수 없는 단말 응답이면 허가값 없이 거절하고 요청은 그대로 둔다")
    void rejectsUnusableResponse() {
        String unlockId = issue().unlockRequestId();

        for (Consumer<Map<String, Object>> broken : List.<Consumer<Map<String, Object>>>of(
                body -> body.put("purpose", "RENT"),
                body -> body.put("requestId", id),
                body -> body.put("issueNo", 2),
                body -> body.put("ephemeralPublicKey", null))) {
            assertRejected(
                    RentalErrorCode.RNT_DEVICE_RESPONSE_INVALID,
                    () -> approve(unlockId, response(unlockId, nonce(5), broken)));
        }
        SignedText forged = TestDevice.on(BIKE).signText(body(unlockId, nonce(5)));
        assertRejected(RentalErrorCode.RNT_DEVICE_RESPONSE_INVALID, () -> approve(unlockId, forged));

        assertThat(request(unlockId)).containsEntry("status", "ISSUED");
        assertThat(approve(unlockId, response(unlockId, nonce(6))).sessionKey()).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-RNT-04 E7 응답에 이 요청의 해제 실행 기록이 있으면 봉인된 기록이 없어도 열림을 먼저 반영하고 허가값 없이 거절한다")
    void appliesEvidenceBeforeRejection(boolean hasSealedRecords) {
        String unlockId = issue().unlockRequestId();
        approve(unlockId, response(unlockId, nonce(5)));
        TestEvent executed = executed(3, unlockId);
        TestEvent opened = opened(4, unlockId, "OPEN_CONFIRMED");
        SignedText response = response(unlockId, nonce(5), body -> {
            body.put("deviceNonce", null);
            body.put("ephemeralPublicKey", null);
            body.put("lockState", "OPEN");
            body.put("recentEvents", List.of(executed.body(), opened.body()));
        });
        SignedText sealed = hasSealedRecords ? device.sealed(executed, opened) : null;

        assertRejected(RentalErrorCode.RNT_ATTEMPT_CLOSED, () -> approve(USER, unlockId, response, sealed));

        assertThat(request(unlockId)).containsEntry("status", "UNLOCKED");
        assertUsage("RIDING", 4);
    }

    @Test
    @DisplayName("F-RNT-04 E7 LTE로 실행 기록이 먼저 왔으면 단말이 다시 열지 않으므로 허가값을 주지 않는다")
    void rejectsExecutedRequest() {
        String unlockId = issue().unlockRequestId();
        SignedText response = response(unlockId, nonce(5));
        approve(unlockId, response);
        rides.send(device, executed(3, unlockId), opened(4, unlockId, "SENSOR_ERROR"));

        assertRejected(RentalErrorCode.RNT_ATTEMPT_CLOSED, () -> approve(unlockId, response));

        assertUsage("TEMP_LOCKED", 2);
        assertThat(rides.anomalies()).containsExactly("SENSOR_ERROR");
    }

    @Test
    @DisplayName("F-RNT-04 A1-3 함께 보낸 봉인된 기록으로 반납되면 허가값을 주지 않는다")
    void rejectsWhenReturnedBySealedRecords() {
        String unlockId = issue().unlockRequestId();
        SignedText sealed = device.sealed(rides.locked(3, id));

        assertRejected(
                RentalErrorCode.RNT_NOT_TEMP_LOCKED,
                () -> approve(USER, unlockId, response(unlockId, nonce(5)), sealed));

        assertThat(rides.rental(id)).containsEntry("status", "ENDED").containsEntry("end_reason", "RETURNED");
    }

    // ---- 예비 경로: 결과

    @Test
    @DisplayName("F-RNT-04 A1-5, R-RNT-05 마지막 허가값에서 10초가 지난 뒤의 상태 보고에 실행 기록이 없으면 해제 실패로 정한다")
    void failsNotExecuted() {
        String unlockId = issue().unlockRequestId();
        approve(unlockId, response(unlockId, nonce(5)));

        report("LOCKED");
        assertThat(request(unlockId)).containsEntry("status", "PENDING_UNLOCK");
        clock.advance(Duration.ofSeconds(11));
        report("LOCKED");

        assertThat(request(unlockId)).containsEntry("status", "FAILED").containsEntry("session_key_enc", null);
        assertUsage("TEMP_LOCKED", 2);
        assertRejected(RentalErrorCode.RNT_ATTEMPT_CLOSED, () -> approve(unlockId, response(unlockId, nonce(5))));
    }

    @Test
    @DisplayName("F-RNT-04 A1-5, R-RNT-04 해제를 실행만 하고 결과를 남기지 못했어도 열려 있으면 대여 중으로 바꾼다")
    void unlocksByExecution() {
        String unlockId = issue().unlockRequestId();
        approve(unlockId, response(unlockId, nonce(5)));
        rides.send(device, executed(3, unlockId));
        assertUsage("TEMP_LOCKED", 2);

        report("OPEN", Map.of("requestId", unlockId, "isExecuted", true, "result", "NONE"));

        assertUsage("RIDING", 3);
        assertThat(request(unlockId)).containsEntry("status", "UNLOCKED");
        assertThat(rides.handlings()).containsExactly("LOCK_RESULT:APPLIED", "UNLOCK_EXEC:APPLIED");
    }

    @Test
    @DisplayName("F-RNT-04 A1-5, R-RNT-05 1번 앱이 전달한 거절이나 마감 뒤에 받은 토큰의 응답에 실행 기록이 없으면 해제 실패로 정한다")
    void failsByApp() {
        String refused = issue().unlockRequestId();
        SignedText permit = approve(refused, response(refused, nonce(5))).permit();

        deliver(EvidenceKind.NOT_EXECUTED_PROOF, device.signText(refusal(refused, permit)));
        assertThat(request(refused)).containsEntry("status", "FAILED");

        String absent = issue().unlockRequestId();
        approve(absent, response(absent, nonce(5)));
        fixture.jdbc()
                .sql("UPDATE permit_token SET permit_issued_at = ? WHERE request_id = ?")
                .params(START.plusMinutes(4), absent)
                .update();
        deliver(EvidenceKind.DEVICE_RESPONSE, response(absent, nonce(6)));

        assertThat(request(absent)).containsEntry("status", "FAILED");
        assertUsage("TEMP_LOCKED", 2);
    }

    @Test
    @DisplayName("F-RNT-04 E2, D-RNT-173 시도 마감이 지난 승인이어도 함께 온 증거는 반영하고 거절한다")
    void appliesEvidenceOfLateApproval() {
        String unlockId = issue().unlockRequestId();
        approve(unlockId, response(unlockId, nonce(5)));
        SignedText sealed = device.sealed(executed(3, unlockId), opened(4, unlockId, "OPEN_CONFIRMED"));
        clock.advance(Duration.ofMinutes(2));

        assertRejected(
                RentalErrorCode.RNT_ATTEMPT_CLOSED,
                () -> approve(USER, unlockId, response(unlockId, nonce(6)), sealed));

        assertUsage("RIDING", 4);
        assertThat(request(unlockId)).containsEntry("status", "UNLOCKED");
    }

    private Map<String, Object> refusal(String unlockId, SignedText permit) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("purpose", "TEMP_UNLOCK");
        body.put("bikeNo", BIKE);
        body.put("requestId", unlockId);
        body.put("deviceNonce", nonce(5));
        body.put("permitRef", permit.signature());
        body.put("bootNo", BOOT);
        body.put("elapsedMs", rents.elapsed());
        return body;
    }

    private void deliver(EvidenceKind kind, SignedText value) {
        deliverDeviceEvidence.execute(DeliverDeviceEvidenceCommand.builder()
                .userId(USER)
                .bikeNo(BIKE)
                .evidences(List.of(DeliverDeviceEvidenceCommand.Evidence.builder()
                        .clientRef("ev-0")
                        .kind(kind)
                        .signedPayload(value.signedPayload())
                        .signature(value.signature())
                        .build()))
                .build());
    }

    private IssueTempUnlockTicketResult issue() {
        return issueTempUnlockTicket.execute(USER, id, TempUnlockReason.NO_SESSION);
    }

    private ApproveTempUnlockResult approve(String unlockId, SignedText response) {
        return approve(USER, unlockId, response, null);
    }

    private ApproveTempUnlockResult approve(
            String userId, String unlockId, SignedText response, @Nullable SignedText sealed) {
        return approveTempUnlock.execute(ApproveTempUnlockCommand.builder()
                .userId(userId)
                .unlockRequestId(unlockId)
                .deviceResponse(response)
                .sealedRecords(sealed)
                .build());
    }

    private SignedText response(String unlockId, String nonce) {
        return response(unlockId, nonce, body -> {});
    }

    private SignedText response(String unlockId, String nonce, Consumer<Map<String, Object>> change) {
        Map<String, Object> body = body(unlockId, nonce);
        change.accept(body);
        return device.signText(body);
    }

    private Map<String, Object> body(String unlockId, String nonce) {
        Map<String, Object> body =
                device.responseBody(unlockId, 1, nonce, Ephemeral.create().publicKey(), BOOT, rents.elapsed());
        body.put("purpose", "TEMP_UNLOCK");
        return body;
    }

    private TestEvent executed(long eventSeq, String unlockId) {
        return TestEvent.of(eventSeq, "UNLOCK_EXEC", id, unlockId, BOOT, rents.elapsed())
                .withContent("purpose", "TEMP_UNLOCK")
                .withContent("deviceNonce", nonce(5));
    }

    private TestEvent opened(long eventSeq, String unlockId, String result) {
        return TestEvent.of(eventSeq, "UNLOCK_RESULT", id, unlockId, BOOT, rents.elapsed())
                .withContent("purpose", "TEMP_UNLOCK")
                .withContent("result", result)
                .withContent("deviceNonce", nonce(5));
    }

    @SafeVarargs
    private void report(String lockState, Map<String, Object>... unlockRecords) {
        Map<String, Object> body = device.statusBody(BOOT, rents.elapsed(), lockState);
        body.put("unlockRecords", List.of(unlockRecords));
        receiveStatusReport.execute(device.message(body));
    }

    private Map<String, Object> request(String unlockId) {
        return fixture.row("SELECT * FROM temp_unlock_request WHERE unlock_request_id = '%s'".formatted(unlockId));
    }

    private void assertUsage(String status, long eventSeq) {
        assertThat(rides.usage()).containsEntry("usage_status", status).containsEntry("state_event_seq", eventSeq);
    }

    private static void assertRejected(RentalErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private static JsonNode payload(SignedText signed) {
        return JSON.readTree(Base64.getDecoder().decode(signed.signedPayload()));
    }
}
