package com.moduta.rental.regional.application.rent;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.tenantEvent;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.ApplyTenantStatus;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.port.CentralSlotPort.BlockReason;
import com.moduta.rental.regional.application.port.PassPort;
import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.application.rent.dto.IssueRentTicketResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rent.PassEligibility;
import com.moduta.rental.regional.domain.rent.PassRejection;
import com.moduta.rental.regional.domain.rent.SlotHolder;
import com.moduta.rental.regional.domain.rent.SlotState;
import java.io.IOException;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

@RentTest
class IssueRentTicketTest {

    @Autowired
    IssueRentTicket issueRentTicket;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    RentScenario scenario;

    @Autowired
    CentralSlotPort slots;

    @Autowired
    PassPort passes;

    @Autowired
    TenantPort tenants;

    @Autowired
    BikePort bikes;

    @Autowired
    PolicyPort policies;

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
    @DisplayName("F-RNT-01 1~3단계 자격을 통과하면 60초짜리 시도권과 허가 토큰을 주고 자전거는 잡지 않는다")
    void issuesTicket() {
        IssueRentTicketResult result = issueRentTicket.execute(USER, BIKE);

        String id = result.getRentRequestId();
        assertThat(result.getResult()).isEqualTo(IssueRentTicketResult.Type.ISSUED);
        assertThat(id).startsWith("001-").hasSize(40);
        assertThat(result.getAttemptDeadlineAt()).isEqualTo(START.plusSeconds(60));
        assertThat(result.getDevicePublicKeys()).containsExactly(device.publicKey());
        assertThat(result.getPassId()).isEqualTo("PASS-1");
        assertThat(result.getRideMinutes()).isEqualTo(60);
        assertThat(result.getReturnableTenantId()).isEqualTo("001");
        assertThat(fixture.row("SELECT * FROM rent_ticket"))
                .containsEntry("rent_request_id", id)
                .containsEntry("user_id", USER)
                .containsEntry("policy_version", "P1")
                .containsEntry("status", "VALID");
        assertThat(fixture.row("SELECT * FROM permit_token"))
                .containsEntry("request_id", id)
                .containsEntry("issue_no", 1)
                .containsEntry("purpose", "RENT");
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("usage_status", "IDLE");
        assertThat(fixture.count("rent_request")).isZero();
        verify(slots, never()).occupy(any(), any());
    }

    @Test
    @DisplayName("F-RNT-01 A4 다른 QR을 찍으면 앞 시도권은 무효가 된다")
    void replacesPreviousTicket() {
        String first = scenario.issueTicket(USER);
        String second = scenario.issueTicket(USER);

        assertThat(fixture.texts("SELECT rent_request_id FROM rent_ticket WHERE status = 'VALID'"))
                .containsExactly(second);
        assertThat(second).isNotEqualTo(first);
    }

    @ParameterizedTest
    @CsvSource({"RIDING", "TEMP_LOCKED"})
    @DisplayName("F-RNT-01 A5 앞 대여가 끝나지 않은 자전거면 시도권 없이 상태 확인용 토큰만 준다")
    void issuesStatusCheck(String usageStatus) {
        ride(usageStatus);

        IssueRentTicketResult result = issueRentTicket.execute(USER, BIKE);

        assertThat(result.getResult()).isEqualTo(IssueRentTicketResult.Type.STATUS_CHECK);
        assertThat(result.getRentRequestId()).isNull();
        assertThat(result.getPassId()).isNull();
        assertThat(fixture.count("rent_ticket")).isZero();
        assertThat(fixture.row("SELECT * FROM permit_token")).containsEntry("purpose", "STATUS_CHECK");
    }

    @Test
    @DisplayName("F-RNT-01 A5 대여 중인 자전거라도 이용권이 없으면 상태 확인을 시키지 않고 대여할 수 없다고 답한다")
    void rejectsBusyBikeWithoutPass() {
        ride("RIDING");
        when(passes.getEligibility(USER)).thenReturn(new PassEligibility(PassRejection.PASS_REQUIRED, null));

        assertRejected(RentalErrorCode.RNT_BIKE_NOT_AVAILABLE);
        assertThat(fixture.count("permit_token")).isZero();
    }

    @Test
    @DisplayName("F-RNT-01 E1 이 지역에서 진행 중인 대여 요청이 있으면 결과 확인 중으로 답한다")
    void rejectsPendingRequest() {
        String id = scenario.approve(device, OTHER_USER);
        occupiedBy("001", id);

        assertRejected(RentalErrorCode.RNT_SLOT_REQUEST_IN_PROGRESS);
    }

    @Test
    @DisplayName("F-RNT-01 E1 이 지역에서 이용 중인 대여가 있으면 먼저 반납하라고 답한다")
    void rejectsRiding() {
        fixture.addRental("001-R1", BIKE, USER, "RIDING");
        occupiedBy("001", "001-R1");

        assertRejected(RentalErrorCode.RNT_SLOT_RENTAL_IN_PROGRESS);
    }

    @Test
    @DisplayName("F-RNT-01 E1 자리에 이미 끝난 대여가 남아 있으면 정리 중으로 답하고 자리 해제를 다시 보낸다")
    void guidesFinishedRental() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);
        occupiedBy("001", id);

        assertRejected(RentalErrorCode.RNT_RETURN_PROCESSING);
        Awaitility.await().untilAsserted(() -> assertThat(scenario.request(id)).containsEntry("slot_seq", 2));
    }

    @Test
    @DisplayName("F-RNT-01 E1, D-RNT-161 다른 지역의 자리에 막히면 사유 하나로 답하고 중앙 rental에 복구를 맡긴다")
    void asksOtherRegion() {
        occupiedBy("002", "002-R1");

        assertRejected(RentalErrorCode.RNT_SLOT_OCCUPIED_OTHER_TENANT);
        verify(slots, timeout(5_000)).requestRecovery(USER, BlockReason.SLOT, new SlotHolder("002", "002-R1"));
    }

    @Test
    @DisplayName("F-RNT-01 E1 탈퇴 처리 중이면 거절한다")
    void rejectsWithdrawing() {
        when(slots.getSlot(USER)).thenReturn(new SlotState(true, null, null));

        assertRejected(RentalErrorCode.RNT_WITHDRAWAL_IN_PROGRESS);
    }

    @Test
    @DisplayName("F-RNT-01 E1 다른 지역의 요금 반영을 기다리면 거절하고 중앙 rental에 복구를 맡긴다")
    void rejectsPendingFee() {
        when(slots.getSlot(USER)).thenReturn(new SlotState(false, null, new SlotHolder("002", "002-R1")));

        assertRejected(RentalErrorCode.RNT_FEE_PENDING);
        verify(slots, timeout(5_000)).requestRecovery(USER, BlockReason.FEE_PENDING, new SlotHolder("002", "002-R1"));
    }

    @Test
    @DisplayName("F-RNT-01 E1 대기가 아닌 자전거면 대여할 수 없다고 답한다")
    void rejectsUnavailableBike() {
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = 'UNPLACED', current_station_id = NULL")
                .update();

        assertRejected(RentalErrorCode.RNT_BIKE_NOT_AVAILABLE);
    }

    @Test
    @DisplayName("F-RNT-01 E1 LTE 이상만 걸린 자전거면 단말 확인이 필요하다고 답한다")
    void rejectsLteFault() {
        fixture.restrict(BIKE, "LTE_FAULT", null, 1);

        assertRejected(RentalErrorCode.RNT_BIKE_DEVICE_CHECK);
    }

    @Test
    @DisplayName("F-RNT-01 E1 운영을 멈춘 지자체면 대여할 수 없는 지역이라고 답한다")
    void rejectsPausedTenant() {
        applyTenantStatus.execute(tenantEvent("APPLY", 4, 4, "PAUSED", null));

        assertRejected(RentalErrorCode.RNT_TENANT_NOT_RENTABLE);
        verify(tenants, never()).getStatus(any());
    }

    @Test
    @DisplayName("F-RNT-01 E1, D-RNT-135 현재 운영 정책이 없으면 거절하고 응답과 따로 policy에 묻는다")
    void rejectsWithoutPolicy() {
        fixture.jdbc().sql("DELETE FROM policy_copy").update();

        assertRejected(RentalErrorCode.RNT_POLICY_NOT_READY);
        verify(policies, timeout(5_000)).getSnapshot();
    }

    @ParameterizedTest
    @CsvSource({
        "ARREARS,RNT_UNPAID_EXISTS",
        "WITHDRAWAL_IN_PROGRESS,RNT_WITHDRAWAL_IN_PROGRESS",
        "PASS_REQUIRED,RNT_PASS_REQUIRED",
        "PASS_REFUNDING,RNT_PASS_REFUNDING"
    })
    @DisplayName("F-RNT-01 E1 billing이 답한 사유를 API 명세서 3.28의 코드로 답한다")
    void rejectsByPass(PassRejection rejection, RentalErrorCode expected) {
        when(passes.getEligibility(USER)).thenReturn(new PassEligibility(rejection, null));

        assertRejected(expected);
        assertThat(fixture.count("rent_ticket")).isZero();
    }

    @Test
    @DisplayName("F-RNT-01 E1 여러 자격에 걸리면 앞 번호의 사유로 답한다")
    void rejectsByFirstReason() {
        when(slots.getSlot(USER)).thenReturn(new SlotState(false, null, new SlotHolder("002", "002-R1")));
        when(passes.getEligibility(USER)).thenReturn(new PassEligibility(PassRejection.ARREARS, null));
        fixture.restrict(BIKE, "LTE_FAULT", null, 1);

        assertRejected(RentalErrorCode.RNT_FEE_PENDING);
        verify(passes, never()).getEligibility(any());
    }

    @Test
    @DisplayName("F-RNT-01 E2, D-RNT-135 사본에 없는 자전거면 거절하고 응답과 따로 bike에 한 번만 묻는다")
    void asksUnknownBike() {
        assertThatThrownBy(() -> issueRentTicket.execute(USER, "001-000009"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_BIKE_NOT_FOUND));
        verify(bikes, timeout(5_000)).getSnapshots(List.of("001-000009"));
    }

    @Test
    @DisplayName("F-RNT-01 E2 단말 공개키가 없는 자전거면 단말 확인이 필요하다고 답한다")
    void rejectsBikeWithoutKey() {
        fixture.jdbc().sql("UPDATE bike_copy SET current_public_key = NULL").update();

        assertRejected(RentalErrorCode.RNT_BIKE_DEVICE_NOT_LINKED);
    }

    @Test
    @DisplayName("API-RNT-01 다른 지역의 자전거 번호면 403으로 답한다")
    void rejectsOtherTenantBike() {
        assertThatThrownBy(() -> issueRentTicket.execute(USER, "002-000001"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_TENANT_MISMATCH));
    }

    @Test
    @DisplayName("F-RNT-01 E3 중앙 rental이 답하지 않으면 자격을 건너뛰지 않고 잠시 후 다시로 답한다")
    void rejectsWithoutCentral() {
        when(slots.getSlot(USER)).thenThrow(noResponse());

        assertRejected(RentalErrorCode.RNT_DEPENDENCY_UNAVAILABLE);
        assertThat(fixture.count("rent_ticket")).isZero();
    }

    @Test
    @DisplayName("F-RNT-01 E3 billing이 답하지 않으면 시도권을 만들지 않는다")
    void rejectsWithoutBilling() {
        when(passes.getEligibility(USER)).thenThrow(noResponse());

        assertRejected(RentalErrorCode.RNT_DEPENDENCY_UNAVAILABLE);
        assertThat(fixture.count("rent_ticket")).isZero();
    }

    @Test
    @DisplayName("F-RNT-01 E3 지자체 상태 사본이 없을 때만 tenant에 물어 사본을 채우고 이어서 판정한다")
    void fillsTenantCopy() {
        fixture.jdbc().sql("DELETE FROM tenant_snapshot").update();
        when(tenants.getStatus(null)).thenReturn(tenantEvent("APPLY", 3, 3, "ACTIVE", null));

        assertThat(issueRentTicket.execute(USER, BIKE).getResult()).isEqualTo(IssueRentTicketResult.Type.ISSUED);
        assertThat(fixture.count("tenant_snapshot")).isOne();
    }

    @Test
    @DisplayName("F-RNT-01 E3 사본이 없는데 tenant도 답하지 않으면 잠시 후 다시로 답한다")
    void rejectsWithoutTenant() {
        fixture.jdbc().sql("DELETE FROM tenant_snapshot").update();
        when(tenants.getStatus(null)).thenThrow(noResponse());

        assertRejected(RentalErrorCode.RNT_DEPENDENCY_UNAVAILABLE);
    }

    private void ride(String usageStatus) {
        fixture.addRental("001-R1", BIKE, OTHER_USER, "RIDING");
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = ?, rental_id = '001-R1', current_station_id = NULL")
                .param(usageStatus)
                .update();
    }

    private void occupiedBy(String tenantId, String number) {
        when(slots.getSlot(USER)).thenReturn(new SlotState(false, new SlotHolder(tenantId, number), null));
    }

    private void assertRejected(RentalErrorCode expected) {
        assertThatThrownBy(() -> issueRentTicket.execute(USER, BIKE))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    static RemoteCallException noResponse() {
        return RemoteCallException.noResponse("시험", new IOException("응답 없음"));
    }
}
