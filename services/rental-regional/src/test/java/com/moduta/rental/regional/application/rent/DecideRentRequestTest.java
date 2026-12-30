package com.moduta.rental.regional.application.rent;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.tenantEvent;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyTenantStatus;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveDeviceEvents;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestCommand;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestCommand.Decision;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rent.SlotRejection;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

@RentTest
class DecideRentRequestTest {

    private static final String ADMIN = "0193d4e7-1da0-7fa4-a501-f4c7b1632060";

    @Autowired
    DecideRentRequest decideRentRequest;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    ReissuePermitToken reissuePermitToken;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    RentScenario scenario;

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

    @Test
    @DisplayName("F-RNT-08 3·4단계 마지막 허가값의 발급 시각으로 확정하고 처리자와 메모, 뒤늦은 확정 알림을 남긴다")
    void confirms() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofSeconds(20));
        reissuePermitToken.execute(USER, id);
        scenario.approve(USER, id, scenario.response(device, id, 2, nonce(2)));
        scenario.escalate(id);
        clock.advance(Duration.ofMinutes(15));

        DecideRentRequestResult result = decide(id, Decision.CONFIRM);

        assertThat(result.status()).isEqualTo(RentRequestStatus.CONFIRMED);
        assertThat(result.decidedBy()).isEqualTo(ADMIN);
        assertThat(result.decidedAt()).isEqualTo(START.plusMinutes(15).plusSeconds(20));
        assertThat(Objects.requireNonNull(result.rental()).startedAt()).isEqualTo(START.plusSeconds(20));
        assertThat(result.rental().dueAt()).isEqualTo(START.plusHours(1).plusSeconds(20));
        assertThat(scenario.request(id))
                .containsEntry("status", "CONFIRMED")
                .containsEntry("decision_basis", "ADMIN")
                .containsEntry("decided_by", ADMIN)
                .containsEntry("decision_memo", "현장 확인");
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("usage_status", "RIDING");
        assertThat(eventTypes()).contains("EV-RNT-01", "EV-RNT-07").doesNotContain("EV-RNT-11");
        verify(slots, never()).reoccupy(any(), any(), anyInt());
    }

    @Test
    @DisplayName("F-RNT-08 3단계, R-RNT-12 반납 예정 시각이 지난 뒤 확정하면 이용 중 알림을 보내지 않는다")
    void skipsOverdueNotice() {
        String id = escalated();
        clock.advance(Duration.ofHours(2));

        decide(id, Decision.CONFIRM);

        assertThat(eventTypes()).contains("EV-RNT-01").doesNotContain("EV-RNT-07");
    }

    @Test
    @DisplayName("F-RNT-08 A1 실패로 정하면 자전거를 대기로 되돌리고 자리와 이용권 사용 표시를 푼다")
    void fails() {
        String id = escalated();

        DecideRentRequestResult result = decide(id, Decision.FAIL);

        assertThat(result.status()).isEqualTo(RentRequestStatus.FAILED);
        assertThat(result.rental()).isNull();
        assertThat(scenario.request(id))
                .containsEntry("status", "FAILED")
                .containsEntry("fail_reason", "ADMIN_FAILED")
                .containsEntry("decided_by", ADMIN)
                .containsEntry("decision_memo", "현장 확인");
        assertThat(fixture.row("SELECT * FROM bike_usage"))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", STATION);
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 1);
        assertThat(eventTypes()).contains("EV-RNT-05", "EV-RNT-11", "EV-RNT-08");
    }

    @Test
    @DisplayName("F-RNT-08 A1, D-RNT-199 탈퇴로 회원 번호를 지운 요청이면 확정은 거절하고, 실패로 정하면 자리 해제는 보내지 않는다")
    void failsWithoutUser() {
        String id = escalated();
        scenario.releaseByReport(id);
        fixture.jdbc().sql("UPDATE rent_request SET user_id = NULL").update();

        assertRejected(id, Decision.CONFIRM, RentalErrorCode.RNT_SLOT_OCCUPIED_BY_OTHER);
        verify(slots, never()).reoccupy(any(), any(), anyInt());

        decide(id, Decision.FAIL);
        assertThat(eventTypes()).contains("EV-RNT-08").doesNotContain("EV-RNT-11");
        JsonNode released =
                OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-08").getFirst().payload();
        assertThat(released.get("userId").isNull()).isTrue();
    }

    @Test
    @DisplayName("F-RNT-08 3단계 신고로 자리를 비운 요청이면 중앙 rental에 자리를 다시 잡은 뒤 확정한다")
    void confirmsReleased() {
        String id = escalated();
        scenario.releaseByReport(id);

        decide(id, Decision.CONFIRM);

        verify(slots).reoccupy(USER, id, 2);
        assertThat(scenario.request(id)).containsEntry("status", "CONFIRMED");
        assertThat(eventTypes()).doesNotContain("EV-RNT-11");
    }

    @Test
    @DisplayName("F-RNT-08 E1 그 사이 결과가 정해졌으면 거절한다")
    void rejectsDecided() {
        String id = escalated();
        receive(id);

        assertRejected(id, Decision.CONFIRM, RentalErrorCode.RNT_REQUEST_ALREADY_DECIDED);
        assertRejected(id, Decision.FAIL, RentalErrorCode.RNT_REQUEST_ALREADY_DECIDED);
        assertThat(fixture.count("rental")).isOne();
    }

    @ParameterizedTest
    @EnumSource(names = {"SLOT_OCCUPIED", "WITHDRAW_LOCKED"})
    @DisplayName("F-RNT-08 E2 이용자의 자리가 찼으면 이상 건 없이 거절하고, 자리가 비면 다시 확정할 수 있다")
    void rejectsOccupied(SlotRejection rejection) {
        String id = escalated();
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), eq(2))).thenReturn(new SlotAnswer(rejection, null));

        assertRejected(id, Decision.CONFIRM, RentalErrorCode.RNT_SLOT_OCCUPIED_BY_OTHER);

        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
        assertThat(fixture.count("anomaly")).isZero();
        assertReleased(3);

        decide(id, Decision.CONFIRM);
        verify(slots).reoccupy(USER, id, 4);
        assertThat(scenario.request(id)).containsEntry("status", "CONFIRMED");
    }

    @Test
    @DisplayName("F-RNT-08 E3, D-RNT-199 이상 건만 남긴 요청이면 자리가 비어도 확정하지 않고 실패만 할 수 있다")
    void rejectsAnomaly() {
        String id = escalated();
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), anyInt())).thenReturn(new SlotAnswer(SlotRejection.SLOT_OCCUPIED, null));
        receive(id);
        when(slots.reoccupy(any(), any(), anyInt())).thenReturn(SlotAnswer.TAKEN);
        fixture.jdbc()
                .sql("UPDATE anomaly SET status = 'CLOSED', closed_by = 'ADMIN-1', closed_at = ?")
                .param(START)
                .update();

        assertRejected(id, Decision.CONFIRM, RentalErrorCode.RNT_REQUEST_NOT_CONFIRMABLE);
        verify(slots, times(1)).reoccupy(any(), any(), anyInt());

        assertThat(decide(id, Decision.FAIL).status()).isEqualTo(RentRequestStatus.FAILED);
    }

    @ParameterizedTest
    @EnumSource(names = {"SLOT_OCCUPIED", "ALREADY_RELEASED"})
    @DisplayName("F-RNT-08 E4, D-RNT-211 중앙 rental이 답하지 않으면 자리 해제를 보내고 잠시 후 다시로 답한다")
    void rejectsWithoutCentral(SlotRejection answer) {
        String id = escalated();
        scenario.releaseByReport(id);
        if (answer == SlotRejection.ALREADY_RELEASED) {
            when(slots.reoccupy(any(), any(), anyInt())).thenReturn(new SlotAnswer(answer, null));
        } else {
            when(slots.reoccupy(any(), any(), anyInt())).thenThrow(IssueRentTicketTest.noResponse());
        }

        assertRejected(id, Decision.CONFIRM, RentalErrorCode.RNT_DEPENDENCY_UNAVAILABLE);

        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
        assertThat(fixture.count("anomaly")).isZero();
        assertReleased(3);
    }

    @Test
    @DisplayName("F-RNT-08 E5 답을 기다리는 사이 자리 차수가 바뀌면 한 번 다시 처리한다")
    void decidesAgain() {
        String id = escalated();
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), eq(2))).thenAnswer(call -> {
            raiseSlotSeq();
            return SlotAnswer.TAKEN;
        });

        assertThat(decide(id, Decision.CONFIRM).status()).isEqualTo(RentRequestStatus.CONFIRMED);
        verify(slots).reoccupy(USER, id, 4);
    }

    @Test
    @DisplayName("F-RNT-08 E5 다시 처리하는 사이 또 바뀌면 자리 해제 없이 잠시 후 다시로 답한다")
    void rejectsWhenChangedAgain() {
        String id = escalated();
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), anyInt())).thenAnswer(call -> {
            raiseSlotSeq();
            return SlotAnswer.TAKEN;
        });

        assertRejected(id, Decision.CONFIRM, RentalErrorCode.RNT_DEPENDENCY_UNAVAILABLE);
        verify(slots, times(2)).reoccupy(any(), any(), anyInt());
        assertThat(eventTypes()).doesNotContain("EV-RNT-11");
    }

    @Test
    @DisplayName("F-RNT-08 E5 답을 기다리는 사이 결과가 정해지면 E1, 이상 건이 생기면 E3으로 답한다")
    void rejectsWhenDecidedMeanwhile() {
        String id = escalated();
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), eq(2))).thenAnswer(call -> {
            when(slots.reoccupy(any(), any(), eq(3))).thenReturn(new SlotAnswer(SlotRejection.SLOT_OCCUPIED, null));
            receive(id);
            return SlotAnswer.TAKEN;
        });
        assertRejected(id, Decision.CONFIRM, RentalErrorCode.RNT_REQUEST_NOT_CONFIRMABLE);

        fixture.jdbc().sql("DELETE FROM anomaly").update();
        int next = (int) scenario.request(id).get("slot_seq") + 1;
        when(slots.reoccupy(any(), any(), eq(next))).thenAnswer(call -> {
            decide(id, Decision.FAIL);
            return SlotAnswer.TAKEN;
        });
        assertRejected(id, Decision.CONFIRM, RentalErrorCode.RNT_REQUEST_ALREADY_DECIDED);
        assertThat(fixture.count("rental")).isZero();
    }

    @Test
    @DisplayName("API-RNT-21 이관되지 않았거나 없는 요청이면 없는 요청으로 답한다")
    void rejectsNotEscalated() {
        String id = scenario.approve(device, USER);

        assertRejected(id, Decision.FAIL, RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND);
        assertRejected(
                "001-0193d4e7-1da0-7fa4-a501-f4c7b1632099", Decision.FAIL, RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND);
        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
    }

    @Test
    @DisplayName("R-RNT-13 운영 종료한 지자체의 요청은 중앙 MASTER만, 그 전에는 지자체 관리자만 처리한다")
    void checksScope() {
        String id = escalated();
        assertRejected(id, Decision.FAIL, true, RentalErrorCode.RNT_ACCESS_DENIED);

        applyTenantStatus.execute(tenantEvent("APPLY", 4, 4, "ENDED", null));
        assertRejected(id, Decision.FAIL, false, RentalErrorCode.RNT_ACCESS_DENIED);

        assertThat(decideRentRequest.execute(command(id, Decision.FAIL, true)).status())
                .isEqualTo(RentRequestStatus.FAILED);
    }

    private String escalated() {
        String id = scenario.approve(device, USER);
        scenario.escalate(id);
        return id;
    }

    /** 단말이 LTE로 보낸 열림 증거 */
    private void receive(String id) {
        receiveDeviceEvents.execute(device.eventReport(BOOT, scenario.elapsed(), scenario.opened(1, id, nonce(1))));
    }

    private void raiseSlotSeq() {
        fixture.jdbc().sql("UPDATE rent_request SET slot_seq = slot_seq + 1").update();
    }

    private DecideRentRequestResult decide(String id, Decision decision) {
        return decideRentRequest.execute(command(id, decision, false));
    }

    private static DecideRentRequestCommand command(String id, Decision decision, boolean isCentralMaster) {
        return DecideRentRequestCommand.builder()
                .rentRequestId(id)
                .decision(decision)
                .memo("현장 확인")
                .adminId(ADMIN)
                .isCentralMaster(isCentralMaster)
                .build();
    }

    private void assertRejected(String id, Decision decision, RentalErrorCode expected) {
        assertRejected(id, decision, false, expected);
    }

    private void assertRejected(String id, Decision decision, boolean isCentralMaster, RentalErrorCode expected) {
        assertThatThrownBy(() -> decideRentRequest.execute(command(id, decision, isCentralMaster)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private void assertReleased(int slotSeq) {
        JsonNode payload =
                OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-11").getLast().payload();
        assertThat(payload.get("releaseReason").asString()).isEqualTo("REPORT_RELEASED");
        assertThat(payload.get("slotSeq").asInt()).isEqualTo(slotSeq);
    }

    private List<String> eventTypes() {
        return OutboxEvents.all(fixture.jdbc()).stream()
                .map(OutboxEvents.Saved::eventType)
                .toList();
    }
}
