package com.moduta.rental.regional.application.device;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceCommand;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceCommand.Evidence;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceResult;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceResult.Received;
import com.moduta.rental.regional.application.device.dto.EvidenceKind;
import com.moduta.rental.regional.application.device.dto.EvidenceResult;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.rent.ReissuePermitToken;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.ride.RideScenario;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.permit.PermitTokenRepository;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rent.SlotRejection;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 앱이 전달한 증거의 판정(S2). 자세한 확정 조건은 {@link RentEvidenceTest}에서 본다. */
@RentTest
class DeliverDeviceEvidenceTest {

    @Autowired
    DeliverDeviceEvidence deliverDeviceEvidence;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    ReissuePermitToken reissuePermitToken;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    PermitTokenRepository tokens;

    @Autowired
    RentScenario scenario;

    @Autowired
    RideScenario rides;

    @Autowired
    CentralSlotPort slots;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void prepare() {
        device = scenario.prepare();
    }

    // ---- 접수

    @Test
    @DisplayName("S2 4·5단계, F-RNT-01 9단계 해제 결과로 확정하고 이용자에게는 대여 요청의 결과도 준다")
    void confirms() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofSeconds(5));

        DeliverDeviceEvidenceResult result = deliver(USER, event(scenario.opened(1, id, nonce(1))));

        assertResults(result, EvidenceResult.ACCEPTED);
        assertThat(Objects.requireNonNull(result.rentRequest()).rentRequestId()).isEqualTo(id);
        assertThat(result.rentRequest().status()).isEqualTo(RentRequestStatus.CONFIRMED);
        assertThat(Objects.requireNonNull(result.rentRequest().rental()).startedAt())
                .isEqualTo(START);
        assertThat(fixture.texts("SELECT received_via || ':' || handling FROM device_event"))
                .containsExactly("APP:APPLIED");
        // 앱으로 받았으므로 위치 확인 시각만 갱신하고 LTE 수신 시각은 그대로다
        assertThat(fixture.count("bike_last_seen WHERE located_at = '2026-12-24T09:00:05+09:00'"
                        + " AND lte_received_at IS NULL"))
                .isOne();
    }

    @Test
    @DisplayName("R-RNT-07 다른 사람이 전달해도 확정하지만 그 사람에게 대여 요청의 결과는 주지 않는다")
    void acceptsFromAnyone() {
        String id = scenario.approve(device, USER);

        DeliverDeviceEvidenceResult result = deliver(OTHER_USER, event(scenario.opened(1, id, nonce(1))));

        assertResults(result, EvidenceResult.ACCEPTED);
        assertThat(result.rentRequest()).isNull();
        assertStatus(id, "CONFIRMED");
    }

    @Test
    @DisplayName("S2 2단계 봉인된 사건 기록을 열어 확정하고, 단말 응답의 열림 기록으로도 확정한다")
    void confirmsFromSealedAndResponse() {
        String id = scenario.approve(device, USER);
        assertResults(deliver(USER, sealed(device.sealed(scenario.opened(1, id, nonce(1))))), EvidenceResult.ACCEPTED);
        assertStatus(id, "CONFIRMED");
        assertThat(fixture.texts("SELECT received_via FROM device_event")).containsExactly("APP_SEALED");

        // 같은 열림이 단말 응답에 실려 와도 다시 확정하지 않는다
        SignedText response = scenario.executedResponse(
                device, id, "OPEN", List.of(scenario.opened(1, id, nonce(1)).body()));
        assertResults(deliver(USER, response(response)), EvidenceResult.ACCEPTED);
        assertThat(fixture.count("rental")).isOne();
    }

    @Test
    @DisplayName("S2 4단계, D-RNT-75 세션 종료 사건은 상태를 바꾸지 않고 기록만 한다")
    void recordsSessionEnd() {
        String id = scenario.approve(device, USER);

        assertResults(
                deliver(USER, event(TestEvent.of(1, "SESSION_END", id, null, BOOT, scenario.elapsed()))),
                EvidenceResult.ACCEPTED);

        assertStatus(id, "PENDING_UNLOCK");
        assertThat(fixture.texts("SELECT handling FROM device_event")).containsExactly("RECORDED");
    }

    @Test
    @DisplayName("F-RNT-03 A2, API-RNT-04 앱이 전달한 잠금 결과로 반납하고 본인에게 대여의 결과를 준다")
    void returnsByApp() {
        rides.placeReturnStation(1, "OPERATING", RideScenario.BEACON);
        String id = scenario.approve(device, USER);

        DeliverDeviceEvidenceResult result =
                deliver(USER, event(scenario.opened(1, id, nonce(1))), event(scenario.locked(2, id)));

        assertResults(result, EvidenceResult.ACCEPTED, EvidenceResult.ACCEPTED);
        assertStatus(id, "CONFIRMED");
        RentalRecord rental = Objects.requireNonNull(result.rental());
        assertThat(rental.getRentalId()).isEqualTo(id);
        assertThat(rental.getStatus()).isEqualTo(RentalStatus.ENDED);
        assertThat(rental.getReturnStationId()).isEqualTo(RideScenario.RETURN_STATION);
        assertThat(result.returnDenyReason()).isNull();
        assertThat(result.isLockIncomplete()).isFalse();
    }

    @Test
    @DisplayName("F-RNT-03 A2, API-RNT-04 반납 불가와 잠금 미완료는 이미 LTE로 처리한 잠금이어도 본인에게만 알려 준다")
    void answersDeniedLock() {
        String id = rides.ride(device);
        TestEvent denied = rides.lockedElsewhere(2, id);
        TestEvent loose = rides.locked(3, id).withContent("isLeverLocked", false);
        rides.send(device, denied, loose);

        DeliverDeviceEvidenceResult own = deliver(USER, event(denied));
        assertThat(own.returnDenyReason()).isEqualTo("NO_BEACON");
        assertThat(own.isLockIncomplete()).isFalse();
        assertThat(Objects.requireNonNull(own.rental()).getUsageStatus()).isEqualTo(UsageStatus.TEMP_LOCKED);

        DeliverDeviceEvidenceResult last = deliver(USER, event(denied), event(loose));
        assertThat(last.returnDenyReason()).isNull();
        assertThat(last.isLockIncomplete()).isTrue();

        DeliverDeviceEvidenceResult other = deliver(OTHER_USER, event(denied), event(loose));
        assertResults(other, EvidenceResult.ACCEPTED, EvidenceResult.ACCEPTED);
        assertThat(other.rental()).isNull();
        assertThat(other.returnDenyReason()).isNull();
        assertThat(other.isLockIncomplete()).isFalse();
    }

    @Test
    @DisplayName("API-RNT-04, 부록 B.3 단말 기록을 지운 뒤 같은 잠금을 다시 전달해도 처음 판정한 사유를 준다")
    void answersDeniedLockAfterCleanup() {
        String id = rides.ride(device);
        TestEvent denied = rides.lockedElsewhere(3, id);
        rides.send(device, denied);
        fixture.jdbc().sql("DELETE FROM device_event WHERE event_seq = 3").update();

        DeliverDeviceEvidenceResult result = deliver(USER, event(denied));

        assertResults(result, EvidenceResult.ACCEPTED);
        assertThat(result.returnDenyReason()).isEqualTo("NO_BEACON");
        assertThat(result.isLockIncomplete()).isFalse();
    }

    @Test
    @DisplayName("API-RNT-04, D-RNT-165 임시잠금 해제로 만든 세션이어도 세션 종료 증거만 보냈으면 대여의 결과를 주지 않는다")
    void hidesRentalForSessionEnd() {
        String id = rides.ride(device);
        fixture.jdbc().sql("""
                        INSERT INTO temp_unlock_request
                            (unlock_request_id, rental_id, reason, status, issued_at, attempt_deadline_at,
                             decided_at)
                        VALUES ('001-T1', ?, 'NO_SESSION', 'UNLOCKED', ?, ?, ?)
                        """).params(id, START, START.plusMinutes(1), START).update();
        TestEvent ended = TestEvent.of(2, "SESSION_END", id, null, BOOT, scenario.elapsed());

        DeliverDeviceEvidenceResult result =
                deliver(USER, response(scenario.response(device, "001-T1", 1, nonce(1), body -> {
                    body.put("purpose", "SESSION_END");
                    body.keySet().removeAll(List.of("issueNo", "deviceNonce", "ephemeralPublicKey"));
                    body.put("recentEvents", List.of(ended.body()));
                })));

        assertResults(result, EvidenceResult.ACCEPTED);
        assertThat(fixture.count("device_event WHERE event_type = 'SESSION_END'"))
                .isOne();
        assertThat(result.rental()).isNull();
    }

    @Test
    @DisplayName("F-RNT-04 4단계, API-RNT-04 앱이 전달한 해제로 대여 중이 되고 본인에게 대여의 결과를 준다")
    void unlocksByApp() {
        String id = rides.ride(device);
        rides.send(device, rides.lockedElsewhere(2, id));

        DeliverDeviceEvidenceResult result = deliver(USER, event(rides.unlocked(3, id)));

        assertThat(Objects.requireNonNull(result.rental()).getUsageStatus()).isEqualTo(UsageStatus.RIDING);
        assertThat(result.returnDenyReason()).isNull();
    }

    // ---- 미실행 증명

    @Test
    @DisplayName("R-RNT-05 1번, D-RNT-217 승인이 뒤바뀌어 와도 거절된 허가값보다 늦게 발급한 허가값이 남은 채 실패로 정하지 않는다")
    void failsWithoutLaterPermit() {
        String id = scenario.approve(device, USER);
        reissuePermitToken.execute(USER, id);
        reissuePermitToken.execute(USER, id);
        SignedText delayed = scenario.response(device, id, 2, nonce(2));
        scenario.approve(USER, id, scenario.response(device, id, 3, nonce(3)));
        clock.advance(Duration.ofSeconds(1));
        Throwable rejected = catchThrowable(() -> scenario.approve(USER, id, delayed));

        deliver(USER, proof(refusal(id, nonce(3), permitSignature(id, 3))));

        assertStatus(id, "FAILED");
        assertThat(fixture.count("permit_token a JOIN permit_token b USING (request_id)"
                        + " WHERE b.issue_no = 3 AND a.permit_issued_at > b.permit_issued_at"))
                .isZero();
        assertThat(rejected).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("F-RNT-01 P2, R-RNT-05 1번 마지막 허가값의 거절이면 실패로 정하고, 앞 허가값의 거절이면 해제 대기로 둔다")
    void failsByRefusal() {
        String id = scenario.approve(device, USER);
        String firstPermit = permitSignature(id, 1);
        clock.advance(Duration.ofSeconds(15));
        reissuePermitToken.execute(USER, id);
        scenario.approve(USER, id, scenario.response(device, id, 2, nonce(2)));

        assertResults(deliver(USER, proof(refusal(id, nonce(1), firstPermit))), EvidenceResult.ACCEPTED);
        assertStatus(id, "PENDING_UNLOCK");

        DeliverDeviceEvidenceResult result = deliver(USER, proof(refusal(id, nonce(2), permitSignature(id, 2))));
        assertResults(result, EvidenceResult.ACCEPTED);
        assertThat(Objects.requireNonNull(result.rentRequest()).status()).isEqualTo(RentRequestStatus.FAILED);
        assertThat(scenario.request(id))
                .containsEntry("decision_basis", "NOT_EXECUTED")
                .containsEntry("fail_reason", "NOT_EXECUTED");
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("usage_status", "IDLE");
    }

    @Test
    @DisplayName("API-RNT-04 요청 번호, 단말 난수, 허가값의 서명 가운데 하나라도 다른 거절은 소속 오류로 버린다")
    void discardsForeignRefusal() {
        String id = scenario.approve(device, USER);
        String permit = permitSignature(id, 1);

        DeliverDeviceEvidenceResult result = deliver(
                USER,
                proof(refusal(id, nonce(9), permit)),
                proof(refusal(id, nonce(1), "AAAA")),
                proof(refusal("001-0193d4e7-1da0-7fa4-a501-f4c7b1632099", nonce(1), permit)));

        assertResults(result, EvidenceResult.DISCARDED, EvidenceResult.DISCARDED, EvidenceResult.DISCARDED);
        assertStatus(id, "PENDING_UNLOCK");
        assertThat(fixture.texts("SELECT DISTINCT anomaly_type FROM anomaly")).containsExactly("NOT_OWNED");
    }

    @Test
    @DisplayName("R-RNT-05 2번 마지막 허가값에서 10초가 지난 뒤 발급한 토큰의 응답에 실행 기록이 없으면 실패로 정한다")
    void failsByLaterResponse() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofSeconds(10));
        reissuePermitToken.execute(USER, id);
        clock.advance(Duration.ofSeconds(5));
        assertResults(deliver(USER, response(scenario.response(device, id, 2, nonce(2)))), EvidenceResult.ACCEPTED);
        assertStatus(id, "PENDING_UNLOCK");

        reissuePermitToken.execute(USER, id);
        assertResults(deliver(USER, response(scenario.response(device, id, 3, nonce(3)))), EvidenceResult.ACCEPTED);
        assertThat(scenario.request(id))
                .containsEntry("status", "FAILED")
                .containsEntry("decision_basis", "NOT_EXECUTED");
    }

    // ---- 예외 흐름

    @Test
    @DisplayName("S2 E2 서명, 소속, 봉인, 형식이 틀린 증거만 버리고 함께 온 다른 증거는 처리한다")
    void discardsBadEvidence() {
        String id = scenario.approve(device, USER);
        String unknown = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632099";
        TestDevice stranger = TestDevice.on(BIKE);
        SignedText unreadable = device.signText(Map.of("purpose", "RENT"));

        DeliverDeviceEvidenceResult result = deliver(
                USER,
                evidence(EvidenceKind.EVENT, stranger.signEvent(scenario.opened(1, id, nonce(1)))),
                event(scenario.opened(7, unknown, nonce(1))),
                sealed(unreadable),
                response(unreadable),
                response(scenario.response(device, unknown, 1, nonce(1))),
                event(scenario.opened(2, id, nonce(1))));

        assertResults(
                result,
                EvidenceResult.DISCARDED,
                EvidenceResult.DISCARDED,
                EvidenceResult.DISCARDED,
                EvidenceResult.DISCARDED,
                EvidenceResult.DISCARDED,
                EvidenceResult.ACCEPTED);
        assertStatus(id, "CONFIRMED");
        assertThat(fixture.texts("SELECT DISTINCT anomaly_type FROM anomaly ORDER BY 1"))
                .containsExactly("BAD_SIGNATURE", "NOT_OWNED");
    }

    @Test
    @DisplayName("S2 E2 봉인된 묶음 안의 사건 하나가 잘못돼도 나머지는 처리하고 접수로 답한다")
    void acceptsPartlyBadSealedRecords() {
        String id = scenario.approve(device, USER);
        TestDevice stranger = TestDevice.on(BIKE);

        DeliverDeviceEvidenceResult result = deliver(
                USER,
                sealed(device.sealed(
                        TestEvent.lockWithoutRental(1, BOOT, scenario.elapsed()).signedBy(stranger),
                        scenario.opened(2, id, nonce(1)))));

        assertResults(result, EvidenceResult.ACCEPTED);
        assertStatus(id, "CONFIRMED");
    }

    @Test
    @DisplayName("S2 E3 이미 처리한 사건은 다시 처리하지 않고 접수로 답한다")
    void acceptsProcessed() {
        String id = scenario.approve(device, USER);
        receiveDeviceEvents.execute(device.eventReport(BOOT, scenario.elapsed(), scenario.opened(1, id, nonce(1))));

        assertResults(deliver(USER, event(scenario.opened(1, id, nonce(1)))), EvidenceResult.ACCEPTED);

        assertThat(fixture.count("device_event")).isOne();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-01")).hasSize(1);
    }

    @Test
    @DisplayName("S2 E4 실패한 뒤 자전거가 바뀐 요청의 열림과 잠금은 접수하되 이상 건과 자리 해제만 남긴다")
    void recordsLateOpen() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        clock.advance(Duration.ofMinutes(1));
        scenario.approve(device, OTHER_USER);

        DeliverDeviceEvidenceResult result =
                deliver(USER, event(scenario.opened(1, id, nonce(1))), event(scenario.locked(2, id)));

        assertResults(result, EvidenceResult.ACCEPTED, EvidenceResult.ACCEPTED);
        assertThat(Objects.requireNonNull(result.rentRequest()).status()).isEqualTo(RentRequestStatus.FAILED);
        assertOpenAfterFail(id);
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("usage_status", "RENT_PENDING");
    }

    @Test
    @DisplayName("S2 E5, D-RNT-190 승인한 단말이 아닌 단말의 응답에 실행 기록이 없으면 접수하되 해제 대기로 둔다")
    void keepsPendingByOtherDevice() {
        String id = scenario.approve(device, USER);
        TestDevice replaced = TestDevice.on(BIKE);
        applyBikeChange.execute(replaced.assetReplacing(device, START.plusDays(1), 2));
        clock.advance(Duration.ofSeconds(30));
        reissuePermitToken.execute(USER, id);

        assertResults(deliver(USER, response(scenario.response(replaced, id, 2, nonce(2)))), EvidenceResult.ACCEPTED);

        assertStatus(id, "PENDING_UNLOCK");
    }

    @Test
    @DisplayName("S2 E6, D-RNT-192 센서 오류를 받은 요청이면 실행 기록이 없거나 실행만 있고 잠긴 응답이 와도 해제 대기로 둔다")
    void keepsPendingAfterSensorError() {
        String id = scenario.approve(device, USER);
        deliver(USER, event(scenario.opened(1, id, nonce(1)).withContent("result", "SENSOR_ERROR")));
        clock.advance(Duration.ofSeconds(30));
        reissuePermitToken.execute(USER, id);
        List<Map<String, Object>> executed = List.of(
                TestEvent.of(1, "UNLOCK_EXEC", id, id, BOOT, scenario.elapsed()).body());

        DeliverDeviceEvidenceResult result = deliver(
                USER,
                response(scenario.response(device, id, 2, nonce(2))),
                response(scenario.response(device, id, 2, nonce(2), body -> {
                    body.put("deviceNonce", null);
                    body.put("ephemeralPublicKey", null);
                    body.put("recentEvents", executed);
                })));

        assertResults(result, EvidenceResult.ACCEPTED, EvidenceResult.ACCEPTED);
        assertStatus(id, "PENDING_UNLOCK");
        assertThat(fixture.texts("SELECT anomaly_type FROM anomaly")).containsExactly("SENSOR_ERROR");
    }

    @Test
    @DisplayName("S2 E6, D-RNT-192 이미 열림 증거를 받은 해제 대기 요청이면 실행 기록이 없는 응답이 와도 실패로 정하지 않는다")
    void keepsPendingAfterOpenEvidence() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofSeconds(15));
        reissuePermitToken.execute(USER, id);
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), anyInt())).thenReturn(new SlotAnswer(SlotRejection.SLOT_OCCUPIED, null));
        deliver(USER, event(scenario.opened(1, id, nonce(1))));

        assertResults(deliver(USER, response(scenario.response(device, id, 2, nonce(2)))), EvidenceResult.ACCEPTED);

        assertStatus(id, "PENDING_UNLOCK");
        assertOpenAfterFail(id);
    }

    @Test
    @DisplayName("S2 E7, D-RNT-194 중앙 rental이 답하지 않으면 그 묶음 전체를 미루고 다른 증거는 처리하며, 다시 보내면 확정한다")
    void defersWithoutCentral() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        clock.advance(Duration.ofSeconds(1));
        when(slots.reoccupy(any(), any(), eq(2)))
                .thenThrow(RemoteCallException.noResponse("시험", new IOException("응답 없음")));
        Consumer<EvidenceResult> deliver = expected -> assertResults(
                deliver(
                        USER,
                        sealed(device.sealed(
                                scenario.opened(1, id, nonce(1)),
                                TestEvent.lockWithoutRental(2, BOOT, scenario.elapsed()))),
                        event(TestEvent.lockWithoutRental(3, BOOT, scenario.elapsed()))),
                expected,
                EvidenceResult.ACCEPTED);

        deliver.accept(EvidenceResult.DEFERRED);
        assertStatus(id, "FAILED");
        assertThat(fixture.texts("SELECT event_seq::text FROM device_event ORDER BY 1"))
                .containsExactly("2", "3");
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-11")).hasSize(2);

        deliver.accept(EvidenceResult.ACCEPTED);
        assertStatus(id, "CONFIRMED");
        verify(slots).reoccupy(USER, id, 4);
    }

    @Test
    @DisplayName("S2 E8, D-RNT-199 신고로 비운 자리가 찼으면 접수하되 이상 건만 남기고 해제 대기로 답한다")
    void recordsReleasedOpen() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), anyInt())).thenReturn(new SlotAnswer(SlotRejection.SLOT_OCCUPIED, null));

        DeliverDeviceEvidenceResult result =
                deliver(USER, event(scenario.opened(1, id, nonce(1))), event(scenario.locked(2, id)));

        assertResults(result, EvidenceResult.ACCEPTED, EvidenceResult.ACCEPTED);
        assertThat(Objects.requireNonNull(result.rentRequest()).status()).isEqualTo(RentRequestStatus.PENDING_UNLOCK);
        assertOpenAfterFail(id);
    }

    @Test
    @DisplayName("S2 E9, D-RNT-211 답을 기다리는 사이 두 번 바뀌면 자리 해제 없이 미룬다")
    void defersWhenChangedAgain() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), anyInt())).thenAnswer(call -> {
            fixture.jdbc()
                    .sql("UPDATE rent_request SET slot_seq = slot_seq + 1")
                    .update();
            return SlotAnswer.TAKEN;
        });

        assertResults(deliver(USER, event(scenario.opened(1, id, nonce(1)))), EvidenceResult.DEFERRED);

        assertStatus(id, "PENDING_UNLOCK");
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-11")).isEmpty();
    }

    @Test
    @DisplayName("API-RNT-04 사본에 없는 자전거면 404, 다른 지역의 자전거면 403, 서명이 Base64가 아니면 400으로 답한다")
    void rejectsRequest() {
        Evidence evidence = event(TestEvent.lockWithoutRental(1, BOOT, scenario.elapsed()));

        assertRejected("001-000009", evidence, RentalErrorCode.RNT_BIKE_NOT_FOUND);
        assertRejected("002-000001", evidence, RentalErrorCode.RNT_TENANT_MISMATCH);
        assertRejected(
                BIKE, evidence(EvidenceKind.EVENT, new SignedText("한글", "AAAA")), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    private DeliverDeviceEvidenceResult deliver(String userId, Evidence... evidences) {
        return deliver(userId, BIKE, evidences);
    }

    /** 증거 구분값은 보낸 순서대로 {@code ev-0}부터 붙인다. */
    private DeliverDeviceEvidenceResult deliver(String userId, String bikeNo, Evidence... evidences) {
        List<Evidence> numbered = new ArrayList<>();
        for (Evidence evidence : evidences) {
            numbered.add(Evidence.builder()
                    .clientRef("ev-" + numbered.size())
                    .kind(evidence.getKind())
                    .signedPayload(evidence.getSignedPayload())
                    .signature(evidence.getSignature())
                    .build());
        }
        return deliverDeviceEvidence.execute(DeliverDeviceEvidenceCommand.builder()
                .userId(userId)
                .bikeNo(bikeNo)
                .evidences(numbered)
                .build());
    }

    private Evidence event(TestEvent event) {
        return evidence(EvidenceKind.EVENT, device.signEvent(event));
    }

    private static Evidence response(SignedText value) {
        return evidence(EvidenceKind.DEVICE_RESPONSE, value);
    }

    private static Evidence proof(SignedText value) {
        return evidence(EvidenceKind.NOT_EXECUTED_PROOF, value);
    }

    private static Evidence sealed(SignedText value) {
        return evidence(EvidenceKind.SEALED_RECORDS, value);
    }

    private static Evidence evidence(EvidenceKind kind, SignedText value) {
        return Evidence.builder()
                .clientRef("ev")
                .kind(kind)
                .signedPayload(value.signedPayload())
                .signature(value.signature())
                .build();
    }

    private SignedText refusal(String id, String deviceNonce, String permitSignature) {
        return device.refusal(id, deviceNonce, permitSignature, BOOT, scenario.elapsed());
    }

    private String permitSignature(String id, int issueNo) {
        return tokens.findAll(id).stream()
                .filter(token -> token.issueNo() == issueNo)
                .flatMap(token -> token.findPermit().stream())
                .map(permit -> permit.value().signature())
                .findFirst()
                .orElseThrow();
    }

    private static void assertResults(DeliverDeviceEvidenceResult result, EvidenceResult... expected) {
        assertThat(result.results()).extracting(Received::result).containsExactly(expected);
        assertThat(result.results())
                .extracting(Received::clientRef)
                .startsWith("ev-0")
                .doesNotHaveDuplicates();
    }

    private void assertStatus(String id, String status) {
        assertThat(scenario.request(id)).containsEntry("status", status);
    }

    private void assertOpenAfterFail(String id) {
        assertThat(fixture.texts("SELECT anomaly_type || ':' || related_id FROM anomaly"))
                .containsExactly("OPEN_AFTER_FAIL:" + id);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-11")
                        .getLast()
                        .payload()
                        .get("slotSeq")
                        .asInt())
                .isEqualTo(scenario.request(id).get("slot_seq"));
        assertThat(fixture.count("rental")).isZero();
    }

    private void assertRejected(String bikeNo, Evidence evidence, RentalErrorCode expected) {
        assertThatThrownBy(() -> deliver(USER, bikeNo, evidence))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
