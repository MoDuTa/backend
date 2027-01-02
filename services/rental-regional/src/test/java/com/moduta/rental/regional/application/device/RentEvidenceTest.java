package com.moduta.rental.regional.application.device;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.rent.ReissuePermitToken;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.report.ApplySiteCheck;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand.SiteResult;
import com.moduta.rental.regional.application.ride.RideScenario;
import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rent.SlotHolder;
import com.moduta.rental.regional.domain.rent.SlotRejection;
import com.moduta.rental.regional.domain.report.RentalEvidenceRepository;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 단말이 LTE로 보낸 증거로 대여 요청의 결과를 정한다(R-RNT-04·05). */
@RentTest
class RentEvidenceTest {

    @Autowired
    ReceiveStatusReport receiveStatusReport;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    ReissuePermitToken reissuePermitToken;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplySiteCheck applySiteCheck;

    @Autowired
    RentScenario scenario;

    @Autowired
    RideScenario rides;

    @Autowired
    RentalEvidenceRepository evidences;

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

    // ---- 확정과 시작 시각

    @Test
    @DisplayName("F-RNT-01 9단계, D-RNT-216 해제 결과 사건으로 확정하고 시작 시각은 그 열림에 쓴 허가값의 발급 시각이다")
    void confirmsFromEvent() {
        String id = approveTwice();

        ReceiveDeviceMessageResult result = send(scenario.opened(1, id, nonce(1)));

        assertThat(result.getAckSeq()).isEqualTo(1);
        assertConfirmed(id, "UNLOCK_EVIDENCE");
        assertThat(fixture.row("SELECT * FROM bike_usage"))
                .containsEntry("usage_status", "RIDING")
                .containsEntry("rental_id", id)
                .containsEntry("current_station_id", null);
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 0);
        // EV-RNT-01. Billing API 명세서 4장이 받는 필드를 모두 담는다
        JsonNode payload = onlyEvent("EV-RNT-01");
        assertThat(payload.get("rentalId").asString()).isEqualTo(id);
        assertThat(payload.get("rentRequestId").asString()).isEqualTo(id);
        assertThat(payload.get("userId").asString()).isEqualTo(USER);
        assertThat(payload.get("passId").asString()).isEqualTo("PASS-1");
        assertThat(payload.get("startedAt").asString()).isEqualTo("2026-12-24T09:00:00+09:00");
        assertThat(payload.get("dueAt").asString()).isEqualTo("2026-12-24T10:00:00+09:00");
        // 제때 확정한 대여는 이용자가 이미 안다
        assertThat(eventTypes()).doesNotContain("EV-RNT-07");
    }

    @Test
    @DisplayName("F-RNT-16 3단계, D-RNT-216 상태 보고의 열림 기록이면 시작 시각은 마지막 허가값의 발급 시각이다")
    void confirmsFromReport() {
        String id = approveTwice();

        report("OPEN", unlock(id, true, "OPEN_CONFIRMED"));

        assertConfirmed(id, "UNLOCK_EVIDENCE");
        assertThat(onlyEvent("EV-RNT-01").get("startedAt").asString()).isEqualTo("2026-12-24T09:00:15+09:00");
    }

    @Test
    @DisplayName("F-RNT-16 3단계 이미 확정한 대여의 열림 기록이 다시 와도 한 번만 확정한다")
    void confirmsOnce() {
        String id = scenario.approve(device, USER);

        send(scenario.opened(1, id, nonce(1)));
        send(scenario.opened(1, id, nonce(1)), scenario.opened(2, id, nonce(1)));
        report("OPEN", unlock(id, true, "OPEN_CONFIRMED"));

        assertThat(fixture.count("rental")).isOne();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-01")).hasSize(1);
    }

    @Test
    @DisplayName("D-RNT-218 해제를 실행했고 결과 없이 열려 있으면 확정하고, 잠겨 있으면 실패로 정하지 않는다")
    void confirmsExecutedAndOpen() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofMinutes(1));

        report("LOCKED", unlock(id, true, "NONE"));
        assertPending(id);

        report("OPEN", unlock(id, true, "NONE"));
        assertConfirmed(id, "UNLOCK_EVIDENCE");
    }

    @Test
    @DisplayName("R-RNT-04, ERD 3.18 실행 중 재부팅으로 확정하면 먼저 받은 해제 실행을 반영한 기록으로 바꿔 관리자 보정이 풀린 기록으로 본다")
    void appliesExecutionReceivedBefore() {
        String id = scenario.approve(device, USER);
        send(executed(1, id));
        assertThat(handlings()).containsExactly("UNLOCK_EXEC:RECORDED");

        report("OPEN", unlock(id, true, "NONE"));

        assertConfirmed(id, "UNLOCK_EVIDENCE");
        assertThat(handlings()).containsExactly("UNLOCK_EXEC:APPLIED");
        assertThat(evidences.findUnlocks(id)).hasSize(1);
    }

    @Test
    @DisplayName("R-RNT-04, ERD 3.18 실행 중 재부팅으로 확정한 뒤에 온 해제 실행도 풀린 기록으로 본다")
    void appliesExecutionReceivedAfter() {
        String id = scenario.approve(device, USER);
        report("OPEN", unlock(id, true, "NONE"));

        send(executed(1, id));

        assertThat(handlings()).containsExactly("UNLOCK_EXEC:APPLIED");
        assertThat(evidences.findUnlocks(id)).hasSize(1);
    }

    @Test
    @DisplayName("ERD 3.18 해제 결과가 있거나 관리자가 확정한 대여의 해제 실행은 기록만 한다")
    void recordsExecutionOnly() {
        String id = scenario.approve(device, USER);
        send(executed(1, id), scenario.opened(2, id, nonce(1)));
        report("OPEN", unlock(id, true, "NONE"));
        assertThat(handlings()).containsExactly("UNLOCK_EXEC:RECORDED", "UNLOCK_RESULT:APPLIED");

        fixture.jdbc().sql("DELETE FROM device_event").update();
        fixture.jdbc()
                .sql("UPDATE rent_request SET decision_basis = 'ADMIN', decided_by = 'ADMIN-1'")
                .update();
        send(executed(3, id));
        assertThat(handlings()).containsExactly("UNLOCK_EXEC:RECORDED");
    }

    @Test
    @DisplayName("R-RNT-04, D-RNT-216 열림 기록 없이 잠금 결과만 와도 확정하고 시작 시각은 마지막 허가값의 발급 시각이다")
    void confirmsFromLockOnly() {
        String id = approveTwice();

        // 확정한 뒤 이어서 반납을 판정한다. S1에는 그 비콘이 없어 임시잠금이다
        assertThat(send(scenario.locked(1, id)).getAckSeq()).isEqualTo(1);

        assertConfirmed(id, "UNLOCK_EVIDENCE");
        assertThat(onlyEvent("EV-RNT-01").get("startedAt").asString()).isEqualTo("2026-12-24T09:00:15+09:00");
    }

    @Test
    @DisplayName("D-RNT-218 다른 대여 요청이 잡은 자전거가 열려 있어도 앞 요청의 실행 기록으로 앞 요청을 확정하지 않는다")
    void ignoresOpenOfNextRequest() {
        String previous = scenario.approve(device, USER);
        scenario.failByAdmin(previous);
        String next = scenario.approve(device, OTHER_USER);

        report("OPEN", unlock(previous, true, "NONE"), unlock(next, true, "NONE"));

        assertThat(scenario.request(previous)).containsEntry("status", "FAILED");
        assertConfirmed(next, "UNLOCK_EVIDENCE");
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-16 7단계 열림과 함께 온 잠금 사건도 확정한 뒤 이어서 반납을 판정하고 확인해 준다")
    void judgesLockOfConfirmedRental() {
        String id = scenario.approve(device, USER);

        ReceiveDeviceMessageResult result = send(scenario.opened(1, id, nonce(1)), scenario.locked(2, id));

        assertThat(result.getAckSeq()).isEqualTo(2);
        assertConfirmed(id, "UNLOCK_EVIDENCE");
        assertThat(handlings()).containsExactly("UNLOCK_RESULT:APPLIED", "LOCK_RESULT:APPLIED");
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("usage_status", "TEMP_LOCKED");
    }

    // ---- 미실행

    @Test
    @DisplayName("R-RNT-05 마지막 허가값에서 10초가 지난 뒤에 만든 상태 보고에 실행 기록이 없으면 실패로 정한다")
    void failsNotExecuted() {
        String id = scenario.approve(device, USER);

        clock.advance(Duration.ofSeconds(10));
        report("LOCKED");
        assertPending(id);

        clock.advance(Duration.ofSeconds(1));
        report("LOCKED");
        assertThat(scenario.request(id))
                .containsEntry("status", "FAILED")
                .containsEntry("decision_basis", "LTE_REPORT")
                .containsEntry("fail_reason", "NOT_EXECUTED");
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("usage_status", "IDLE");
        assertThat(eventTypes()).contains("EV-RNT-11", "EV-RNT-08");
    }

    @Test
    @DisplayName("F-RNT-16 E4, D-RNT-190 승인한 뒤 단말이 교체되면 새 단말의 보고에 실행 기록이 없어도 해제 대기로 둔다")
    void keepsPendingAfterReplacement() {
        String id = scenario.approve(device, USER);
        TestDevice replaced = TestDevice.on(BIKE);
        applyBikeChange.execute(replaced.assetReplacing(device, START.plusDays(1), 2));
        clock.advance(Duration.ofMinutes(2));

        receiveStatusReport.execute(replaced.message(replaced.statusBody(BOOT, scenario.elapsed(), "LOCKED")));

        assertPending(id);
    }

    @Test
    @DisplayName("F-RNT-16 E7, D-RNT-192 센서 오류를 받은 요청이면 뒤에 온 보고에 실행 기록이 없어도 해제 대기로 둔다")
    void keepsPendingAfterSensorError() {
        String id = scenario.approve(device, USER);
        report("OPEN", unlock(id, true, "SENSOR_ERROR"));
        clock.advance(Duration.ofDays(2));

        report("LOCKED");

        assertPending(id);
    }

    @Test
    @DisplayName("F-RNT-16 E8, D-RNT-193 센서 오류가 다시 와도 이상 건은 하나이고 관리자가 닫은 뒤에도 같다")
    void leavesSensorErrorOnce() {
        String id = scenario.approve(device, USER);
        TestEvent failed = scenario.opened(1, id, nonce(1)).withContent("result", "SENSOR_ERROR");
        Map<String, Object> body = device.statusBody(BOOT, scenario.elapsed(), "OPEN", failed);
        body.put("unlockRecords", List.of(unlock(id, true, "SENSOR_ERROR")));

        receiveStatusReport.execute(device.message(body, failed));
        fixture.jdbc()
                .sql("UPDATE anomaly SET status = 'CLOSED', closed_by = 'ADMIN-1', closed_at = ?")
                .param(START)
                .update();
        report("OPEN", unlock(id, true, "SENSOR_ERROR"));

        assertPending(id);
        assertThat(fixture.texts("SELECT anomaly_type || ':' || related_id FROM anomaly"))
                .containsExactly("SENSOR_ERROR:" + id);
    }

    // ---- 실패한 뒤의 열림

    @Test
    @DisplayName("R-RNT-04 실패한 뒤 자전거도 자리도 그대로면 새 차수로 자리를 잡아 확정하고 이용자에게 한 번 알린다")
    void confirmsLate() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        clock.advance(Duration.ofMinutes(5));

        send(scenario.opened(1, id, nonce(1)));
        report("OPEN", unlock(id, true, "OPEN_CONFIRMED"));

        // 실패하면서 보낸 해제가 1, 다시 잡은 자리가 2
        verify(slots).reoccupy(USER, id, 2);
        assertConfirmed(id, "LATE_EVIDENCE");
        assertThat(fixture.row("SELECT * FROM bike_usage"))
                .containsEntry("usage_status", "RIDING")
                .containsEntry("rental_id", id);
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 0);
        assertThat(fixture.texts("SELECT anomaly_type FROM anomaly")).containsExactly("OPEN_AFTER_FAIL");
        JsonNode notice = onlyEvent("EV-RNT-07");
        assertThat(notice.get("alertType").asString()).isEqualTo("LATE_CONFIRMED");
        assertThat(notice.get("targetUserId").asString()).isEqualTo(USER);
        assertThat(notice.get("validUntil").asString()).isEqualTo("2026-12-24T10:00:00+09:00");
    }

    @Test
    @DisplayName("R-RNT-08·12 뒤늦게 확정하면서 함께 온 잠금으로 반납까지 됐으면 이용 중 알림을 보내지 않는다")
    void skipsLateNotice() {
        rides.placeReturnStation(1, "OPERATING", RideScenario.BEACON);
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);

        send(scenario.opened(1, id, nonce(1)), scenario.locked(2, id));

        assertConfirmed(id, "LATE_EVIDENCE");
        assertThat(rides.rental(id)).containsEntry("status", "ENDED");
        assertThat(rides.alerts()).containsExactly("RETURN_DONE");
    }

    @Test
    @DisplayName("EV-RNT-07, D-RNT-139 자리를 다시 잡은 대여의 반납이면 잠금 결과를 받은 시각을 비워 알림 지연을 재지 않게 한다")
    void hidesLockReceivedAtWhenSlotRetaken() {
        rides.placeReturnStation(1, "OPERATING", RideScenario.BEACON);
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);

        send(scenario.opened(1, id, nonce(1)), scenario.locked(2, id));

        JsonNode notice = onlyEvent("EV-RNT-07");
        assertThat(notice.get("alertType").asString()).isEqualTo("RETURN_DONE");
        assertThat(notice.get("params").get("lockReceivedAt").isNull()).isTrue();
        assertThat((int) scenario.request(id).get("slot_seq")).isPositive();
    }

    @Test
    @DisplayName("R-RNT-08·12 뒤늦게 확정하면서 함께 온 잠금이 반납 불가면 아직 이용 중이므로 두 알림을 모두 보낸다")
    void noticesLateConfirmationWhenDenied() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);

        send(scenario.opened(1, id, nonce(1)), scenario.locked(2, id));

        assertThat(rides.alerts()).containsExactlyInAnyOrder("RETURN_DENIED", "LATE_CONFIRMED");
    }

    @Test
    @DisplayName("R-RNT-12 반납 예정 시각이 지난 뒤 확정하면 이용 중 알림을 보내지 않는다")
    void skipsOverdueNotice() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        clock.advance(Duration.ofHours(2));

        send(scenario.opened(1, id, nonce(1)));

        assertConfirmed(id, "LATE_EVIDENCE");
        assertThat(eventTypes()).doesNotContain("EV-RNT-07");
    }

    @Test
    @DisplayName("F-RNT-16 E5, D-RNT-152 실패한 뒤 자전거를 다른 이용자가 잡았으면 이상 건 하나와 자리 해제만 남긴다")
    void leavesAnomalyWhenBikeChanged() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        clock.advance(Duration.ofMinutes(1));
        String next = scenario.approve(device, OTHER_USER);

        ReceiveDeviceMessageResult result = send(scenario.opened(1, id, nonce(1)), scenario.locked(2, id));

        assertThat(result.getAckSeq()).isEqualTo(2);
        assertOnlyAnomaly(id, "REQUEST_FAILED");
        assertPending(next);
        verify(slots, never()).reoccupy(any(), any(), anyInt());
        assertThat(fixture.texts("SELECT DISTINCT handling FROM device_event")).containsExactly("RECORDED");
    }

    @Test
    @DisplayName("F-RNT-16 E5, D-RNT-152 실패한 뒤 자전거가 다른 이용자를 거쳐 다시 대기가 됐어도 확정하지 않는다")
    void leavesAnomalyWhenBikeIdleAgain() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        clock.advance(Duration.ofMinutes(1));
        scenario.failByAdmin(scenario.approve(device, OTHER_USER));
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("usage_status", "IDLE");

        send(scenario.opened(1, id, nonce(1)));

        assertOnlyAnomaly(id, "REQUEST_FAILED");
        verify(slots, never()).reoccupy(any(), any(), anyInt());
    }

    @Test
    @DisplayName("F-RNT-25, D-RNT-152 실패한 뒤 미발견으로 분실된 자전거는 늦은 열림 기록이 와도 분실을 유지하고 이상 건만 남긴다")
    void keepsLostBikeWithLateOpen() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        clock.advance(Duration.ofMinutes(1));
        assertThat(applySiteCheck
                        .execute(ApplySiteCheckCommand.builder()
                                .bikeNo(BIKE)
                                .reportId("P1")
                                .decisionId("D1")
                                .siteResult(SiteResult.NOT_FOUND)
                                .checkedAt(START.plusSeconds(30))
                                .build())
                        .rejectCode())
                .isNull();

        send(scenario.opened(1, id, nonce(1)));

        assertOnlyAnomaly(id, "REQUEST_FAILED");
        assertThat(fixture.row("SELECT * FROM bike_usage"))
                .containsEntry("usage_status", "UNRECOVERED")
                .containsEntry("lost_cause", "NOT_FOUND")
                .containsEntry("rental_id", null);
    }

    @Test
    @DisplayName("F-RNT-16 E5 실패한 뒤 이용자의 자리가 찼으면 확정하지 않고, 자리가 빈 뒤 같은 기록이 와도 확정하지 않는다")
    void leavesAnomalyWhenSlotOccupied() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        when(slots.reoccupy(any(), any(), anyInt())).thenReturn(occupied());

        send(scenario.opened(1, id, nonce(1)));
        when(slots.reoccupy(any(), any(), anyInt())).thenReturn(SlotAnswer.TAKEN);
        report("OPEN", unlock(id, true, "OPEN_CONFIRMED"));

        assertOnlyAnomaly(id, "REQUEST_FAILED");
        verify(slots, times(1)).reoccupy(any(), any(), anyInt());
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("usage_status", "IDLE");
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    @DisplayName("F-RNT-16 E6, D-RNT-191 중앙 rental이 답하지 않으면 확인해 주지 않고 자리를 풀며, 다시 오면 새 차수로 확정한다")
    void defersWithoutCentral(boolean isNoResponse) {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        if (isNoResponse) {
            when(slots.reoccupy(any(), any(), eq(2))).thenThrow(noResponse());
        } else {
            when(slots.reoccupy(any(), any(), eq(2))).thenReturn(new SlotAnswer(SlotRejection.ALREADY_RELEASED, null));
        }

        assertThat(send(scenario.opened(1, id, nonce(1))).getAckSeq()).isZero();
        assertThat(fixture.count("device_event")).isZero();
        assertThat(fixture.count("anomaly")).isZero();
        assertThat(lastRelease().get("slotSeq").asInt()).isEqualTo(3);

        assertThat(send(scenario.opened(1, id, nonce(1))).getAckSeq()).isEqualTo(1);
        verify(slots).reoccupy(USER, id, 4);
        assertConfirmed(id, "LATE_EVIDENCE");
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    @DisplayName("F-RNT-16 E6 미룬 뒤 다시 왔을 때 그사이 자전거가 바뀌었거나 자리가 찼으면 이상 건만 남긴다")
    void leavesAnomalyAfterDeferral(boolean isBikeChanged) {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        clock.advance(Duration.ofMinutes(1));
        when(slots.reoccupy(any(), any(), eq(2))).thenThrow(noResponse());
        assertThat(send(scenario.opened(1, id, nonce(1))).getAckSeq()).isZero();
        if (isBikeChanged) {
            scenario.approve(device, OTHER_USER);
        } else {
            when(slots.reoccupy(any(), any(), eq(4))).thenReturn(occupied());
        }

        assertThat(send(scenario.opened(1, id, nonce(1))).getAckSeq()).isEqualTo(1);

        assertOnlyAnomaly(id, "REQUEST_FAILED");
        verify(slots, times(isBikeChanged ? 1 : 2)).reoccupy(any(), any(), anyInt());
    }

    @Test
    @DisplayName("F-RNT-16 E6 확정을 미룬 대여의 뒤 사건도 미루고 다른 대여의 사건은 처리한다")
    void processesOthersWhenDeferred() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        clock.advance(Duration.ofSeconds(1));
        when(slots.reoccupy(any(), any(), anyInt())).thenThrow(noResponse());

        ReceiveDeviceMessageResult result = send(
                scenario.opened(1, id, nonce(1)),
                scenario.locked(2, id),
                TestEvent.lockWithoutRental(3, BOOT, scenario.elapsed()));

        assertThat(result.getAckSeq()).isZero();
        assertThat(fixture.texts("SELECT event_seq::text FROM device_event")).containsExactly("3");
    }

    // ---- 신고로 자리를 비운 요청

    @Test
    @DisplayName("R-RNT-04 신고로 자리를 비운 요청이라도 이용자의 자리가 비어 있으면 확정한다")
    void confirmsReleased() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);

        send(scenario.opened(1, id, nonce(1)));

        verify(slots).reoccupy(USER, id, 2);
        assertConfirmed(id, "LATE_EVIDENCE");
        assertThat(eventTypes()).contains("EV-RNT-07");
    }

    @ParameterizedTest
    @EnumSource(names = {"SLOT_OCCUPIED", "WITHDRAW_LOCKED", "FEE_PENDING"})
    @DisplayName("F-RNT-16 E9, D-RNT-199 신고로 비운 자리가 찼으면 이상 건만 남기고, 나중에 처음 온 잠금도 기록만 한다")
    void leavesAnomalyWhenReleasedSlotOccupied(SlotRejection rejection) {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), anyInt())).thenReturn(new SlotAnswer(rejection, null));

        send(scenario.opened(1, id, nonce(1)));
        when(slots.reoccupy(any(), any(), anyInt())).thenReturn(SlotAnswer.TAKEN);
        ReceiveDeviceMessageResult later = send(scenario.locked(2, id));

        assertThat(later.getAckSeq()).isEqualTo(2);
        assertPending(id);
        assertOnlyAnomaly(id, "REPORT_RELEASED");
        verify(slots, times(1)).reoccupy(any(), any(), anyInt());

        // 열림 증거를 받은 요청이라 실행 기록이 없는 보고로도 실패로 정하지 않는다
        clock.advance(Duration.ofMinutes(5));
        report("LOCKED");
        assertPending(id);
    }

    @Test
    @DisplayName("F-RNT-16 E9 탈퇴 확정으로 회원 번호를 지운 요청이면 이상 건만 남기고 자리 해제는 보내지 않는다")
    void leavesAnomalyWithoutUser() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);
        fixture.jdbc().sql("UPDATE rent_request SET user_id = NULL").update();

        send(scenario.opened(1, id, nonce(1)));

        assertPending(id);
        assertThat(fixture.texts("SELECT anomaly_type FROM anomaly")).containsExactly("OPEN_AFTER_FAIL");
        assertThat(eventTypes()).doesNotContain("EV-RNT-11");
        verify(slots, never()).reoccupy(any(), any(), anyInt());
    }

    // ---- 답을 기다리는 사이의 변경

    @Test
    @DisplayName("F-RNT-16 E10, D-RNT-211 답을 기다리는 사이 자리 차수가 바뀌면 새 차수로 한 번 다시 판정한다")
    void judgesAgainWhenChanged() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), eq(2))).thenAnswer(call -> {
            raiseSlotSeq(id);
            return SlotAnswer.TAKEN;
        });

        send(scenario.opened(1, id, nonce(1)));

        verify(slots).reoccupy(USER, id, 4);
        assertConfirmed(id, "LATE_EVIDENCE");
        assertThat(eventTypes()).doesNotContain("EV-RNT-11");
    }

    @Test
    @DisplayName("F-RNT-16 E10 다시 판정하는 사이 또 바뀌면 자리 해제 없이 미룬다")
    void defersWhenChangedAgain() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), anyInt())).thenAnswer(call -> {
            raiseSlotSeq(id);
            return SlotAnswer.TAKEN;
        });

        assertThat(send(scenario.opened(1, id, nonce(1))).getAckSeq()).isZero();

        assertPending(id);
        verify(slots, times(2)).reoccupy(any(), any(), anyInt());
        assertThat(eventTypes()).doesNotContain("EV-RNT-11");
        assertThat(fixture.count("device_event")).isZero();
    }

    @Test
    @DisplayName("F-RNT-16 E10 답을 기다리는 사이 관리자가 실패로 정했으면 실패한 요청의 규칙으로 다시 판정한다")
    void judgesAgainAfterFailure() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), eq(2))).thenAnswer(call -> {
            scenario.failByAdmin(id);
            return SlotAnswer.TAKEN;
        });

        send(scenario.opened(1, id, nonce(1)));

        // 관리자의 실패 확정이 보낸 해제가 3, 다시 잡은 자리가 4
        verify(slots).reoccupy(USER, id, 4);
        assertConfirmed(id, "LATE_EVIDENCE");
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("usage_status", "RIDING");
    }

    @Test
    @DisplayName("F-RNT-16 E10 답을 기다리는 사이 다른 판정이 이상 건을 남겼으면 기록만 한다")
    void recordsWhenAnomalyAppears() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), eq(2))).thenAnswer(call -> {
            when(slots.reoccupy(any(), any(), eq(3))).thenReturn(occupied());
            report("OPEN", unlock(id, true, "OPEN_CONFIRMED"));
            return SlotAnswer.TAKEN;
        });

        assertThat(send(scenario.opened(1, id, nonce(1))).getAckSeq()).isEqualTo(1);

        assertPending(id);
        assertOnlyAnomaly(id, "REPORT_RELEASED");
    }

    /** 09:00:00과 09:00:15에 허가값을 두 번 받은 요청. 단말 난수는 {@code nonce(1)}, {@code nonce(2)}다. */
    private String approveTwice() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofSeconds(15));
        reissuePermitToken.execute(USER, id);
        scenario.approve(USER, id, scenario.response(device, id, 2, nonce(2)));
        return id;
    }

    private ReceiveDeviceMessageResult send(TestEvent... events) {
        return receiveDeviceEvents.execute(device.eventReport(BOOT, scenario.elapsed(), events));
    }

    private TestEvent executed(long eventSeq, String id) {
        return TestEvent.of(eventSeq, "UNLOCK_EXEC", id, id, BOOT, scenario.elapsed())
                .withContent("deviceNonce", nonce(1));
    }

    private List<String> handlings() {
        return fixture.texts("SELECT event_type || ':' || handling FROM device_event ORDER BY event_seq");
    }

    @SafeVarargs
    private void report(String lockState, Map<String, Object>... unlockRecords) {
        Map<String, Object> body = device.statusBody(BOOT, scenario.elapsed(), lockState);
        body.put("unlockRecords", List.of(unlockRecords));
        receiveStatusReport.execute(device.message(body));
    }

    private static Map<String, Object> unlock(String id, boolean isExecuted, String result) {
        return Map.of("requestId", id, "isExecuted", isExecuted, "result", result);
    }

    private void raiseSlotSeq(String id) {
        fixture.jdbc()
                .sql("UPDATE rent_request SET slot_seq = slot_seq + 1 WHERE rent_request_id = ?")
                .param(id)
                .update();
    }

    private static SlotAnswer occupied() {
        return new SlotAnswer(SlotRejection.SLOT_OCCUPIED, new SlotHolder("002", "002-R1"));
    }

    private static RemoteCallException noResponse() {
        return RemoteCallException.noResponse("시험", new IOException("응답 없음"));
    }

    private void assertConfirmed(String id, String basis) {
        assertThat(scenario.request(id))
                .containsEntry("status", "CONFIRMED")
                .containsEntry("decision_basis", basis)
                .containsEntry("session_key_enc", null);
        assertThat(fixture.count("rental WHERE rental_id = '%s'".formatted(id))).isOne();
    }

    private void assertPending(String id) {
        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
    }

    private void assertOnlyAnomaly(String id, String releaseReason) {
        assertThat(fixture.count("rental")).isZero();
        assertThat(fixture.texts("SELECT anomaly_type || ':' || related_id FROM anomaly"))
                .containsExactly("OPEN_AFTER_FAIL:" + id);
        assertThat(lastRelease().get("rentRequestId").asString()).isEqualTo(id);
        assertThat(lastRelease().get("releaseReason").asString()).isEqualTo(releaseReason);
        assertThat(lastRelease().get("slotSeq").asInt())
                .isEqualTo(scenario.request(id).get("slot_seq"));
    }

    private JsonNode lastRelease() {
        return OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-11").getLast().payload();
    }

    private JsonNode onlyEvent(String type) {
        List<OutboxEvents.Saved> events = OutboxEvents.ofType(fixture.jdbc(), type);
        assertThat(events).hasSize(1);
        return events.getFirst().payload();
    }

    private List<String> eventTypes() {
        return OutboxEvents.all(fixture.jdbc()).stream()
                .map(OutboxEvents.Saved::eventType)
                .toList();
    }
}
