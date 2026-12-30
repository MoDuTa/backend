package com.moduta.rental.regional.application.rent;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.policy;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.tenantEvent;
import static com.moduta.rental.regional.application.rent.IssueRentTicketTest.noResponse;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyPolicyChange;
import com.moduta.rental.regional.application.copy.ApplyTenantStatus;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.port.PassPort;
import com.moduta.rental.regional.application.rent.dto.ApproveRentResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.copy.PolicyChange;
import com.moduta.rental.regional.domain.permit.DeviceCrypto.Ephemeral;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rent.PassRejection;
import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rent.SlotHolder;
import com.moduta.rental.regional.domain.rent.SlotRejection;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

@RentTest
class ApproveRentTest {

    @Autowired
    ReissuePermitToken reissuePermitToken;

    @Autowired
    ApplyPolicyChange applyPolicyChange;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    RentScenario scenario;

    @Autowired
    CentralSlotPort slots;

    @Autowired
    PassPort passes;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void prepare() {
        device = scenario.prepare();
    }

    // ---- 기본 흐름

    @Test
    @DisplayName("F-RNT-01 5~7단계 자전거, 자리, 이용권을 차례로 잡고 단말만 풀 수 있는 세션 키를 담은 허가값을 준다")
    void approves() {
        String id = scenario.issueTicket(USER);
        clock.advance(Duration.ofSeconds(5));
        Ephemeral ephemeral = Ephemeral.create();

        ApproveRentResult result = scenario.approve(
                USER,
                id,
                scenario.response(
                        device, id, 1, nonce(1), body -> body.put("ephemeralPublicKey", ephemeral.publicKey())));

        assertThat(result.getResult()).isEqualTo(ApproveRentResult.Type.PERMIT_ISSUED);
        assertThat(result.getRentRequestId()).isEqualTo(id);
        assertThat(result.getPermitIssuedAt()).isEqualTo(START.plusSeconds(5));
        assertThat(result.getDeliverBy()).isEqualTo(START.plusSeconds(13));
        assertThat(result.getAttemptDeadlineAt()).isEqualTo(START.plusSeconds(60));
        assertThat(result.getPassId()).isEqualTo("PASS-1");
        assertThat(result.getRental()).isNull();

        JsonNode permit = permit(result);
        assertThat(permit.get("purpose").asString()).isEqualTo("RENT");
        assertThat(permit.get("rentalId").asString()).isEqualTo(id);
        assertThat(permit.get("deviceNonce").asString()).isEqualTo(nonce(1));
        // 1회 이용 60분 + 지자체 도난 기준 4시간
        assertThat(permit.get("sessionValidSeconds").asInt()).isEqualTo(5 * 3600);
        assertThat(permit.get("ackSeq").asInt()).isZero();
        assertThat(ephemeral.openSessionKey(
                        BIKE, id, nonce(1), permit.get("sessionKeyEnc").asString()))
                .isEqualTo(result.getSessionKey())
                .hasSize(44);

        assertThat(scenario.request(id))
                .containsEntry("status", "PENDING_UNLOCK")
                .containsEntry("station_id", STATION)
                .containsEntry("slot_result", "TAKEN")
                .containsEntry("pass_mark_result", "MARKED")
                .containsEntry("slot_seq", 0)
                .containsEntry("device_key", Base64.getDecoder().decode(device.publicKey()));
        assertThat(fixture.row("SELECT * FROM bike_usage"))
                .containsEntry("usage_status", "RENT_PENDING")
                .containsEntry("rent_request_id", id);
        assertThat(fixture.texts("SELECT status FROM rent_ticket")).containsExactly("USED");
        assertStock(0);
        assertThat(eventTypes()).containsExactly("EV-RNT-05");

        var order = inOrder(slots, passes);
        order.verify(slots).occupy(USER, id);
        order.verify(passes).mark(any(), eq(USER));
        verify(passes, never()).findMarked(any());
    }

    @Test
    @DisplayName("D-RNT-40 세션 키는 암호화해 저장하고 평문을 남기지 않는다")
    void encryptsSessionKey() {
        String id = scenario.issueTicket(USER);

        ApproveRentResult result = scenario.approve(USER, id, scenario.response(device, id, 1, nonce(1)));

        byte[] saved = (byte[]) scenario.request(id).get("session_key_enc");
        byte[] plain = Base64.getDecoder().decode(Objects.requireNonNull(result.getSessionKey()));
        assertThat(new String(saved, StandardCharsets.ISO_8859_1))
                .doesNotContain(new String(plain, StandardCharsets.ISO_8859_1));
    }

    @Test
    @DisplayName("R-RNT-06 승인한 단말 응답으로 그 부팅의 시각 기준점을 남긴다")
    void leavesAnchor() {
        String id = scenario.issueTicket(USER);
        clock.advance(Duration.ofSeconds(5));

        scenario.approve(USER, id, scenario.response(device, id, 1, nonce(1)));

        // 09:00:05에 받았고 단말은 켠 지 한 시간 5초가 지났다. 토큰을 발급한 09:00:00보다 먼저 답할 수 없다
        assertThat(fixture.count("device_boot_anchor WHERE boot_no = 3"
                        + " AND approved_boot_from = '2026-12-24T07:59:55+09:00'"
                        + " AND boot_to = '2026-12-24T08:00:00+09:00'"))
                .isOne();
    }

    // ---- 자동 재확인

    @Test
    @DisplayName("F-RNT-01 A1-3 다시 승인하면 같은 세션 키로 새 허가값을 주고 자리와 이용권은 다시 잡지 않는다")
    void approvesAgain() {
        String id = scenario.issueTicket(USER);
        ApproveRentResult first = scenario.approve(USER, id, scenario.response(device, id, 1, nonce(1)));
        clock.advance(Duration.ofSeconds(15));
        reissuePermitToken.execute(USER, id);

        ApproveRentResult second = scenario.approve(USER, id, scenario.response(device, id, 2, nonce(2)));

        assertThat(second.getSessionKey()).isEqualTo(first.getSessionKey());
        assertThat(permit(second).get("deviceNonce").asString()).isEqualTo(nonce(2));
        assertThat(second.getPermitIssuedAt()).isEqualTo(START.plusSeconds(15));
        assertThat(second.getAttemptDeadlineAt()).isEqualTo(START.plusSeconds(60));
        verify(slots, times(1)).occupy(any(), any());
        verify(passes, times(1)).mark(any(), any());
    }

    @Test
    @DisplayName("F-RNT-01 A1, D-RNT-217 첫 허가값에서 10초가 지난 응답에 해제 실행 기록이 없어도 실패로 정하지 않는다")
    void doesNotFailOnRetry() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofSeconds(40));
        reissuePermitToken.execute(USER, id);

        scenario.approve(USER, id, scenario.response(device, id, 2, nonce(2)));

        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
    }

    @Test
    @DisplayName("API-RNT-03 답을 받지 못해 같은 단말 난수로 다시 보내면 저장한 허가값을 그대로 준다")
    void returnsSamePermit() {
        String id = scenario.issueTicket(USER);
        SignedText response = scenario.response(device, id, 1, nonce(1));
        ApproveRentResult first = scenario.approve(USER, id, response);
        clock.advance(Duration.ofSeconds(4));

        ApproveRentResult second = scenario.approve(USER, id, response);

        assertThat(second.getPermit()).isEqualTo(first.getPermit());
        assertThat(second.getSessionKey()).isEqualTo(first.getSessionKey());
        assertThat(second.getPermitIssuedAt()).isEqualTo(START);
        assertThat(second.getDeliverBy()).isEqualTo(START.plusSeconds(8));
    }

    @Test
    @DisplayName("API-RNT-03 이미 허가값을 준 발급 번호에 다른 단말 난수가 오면 400으로 답한다")
    void rejectsAnotherNonceOfUsedToken() {
        String id = scenario.approve(device, USER);

        assertRejected(id, scenario.response(device, id, 1, nonce(2)), RentalErrorCode.RNT_DEVICE_RESPONSE_INVALID);
        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
    }

    @Test
    @DisplayName("API-RNT-03, D-RNT-217 뒤 발급 번호로 허가값을 준 뒤 앞 번호의 응답이 늦게 오면 허가값을 주지 않는다")
    void rejectsEarlierTokenAfterLaterPermit() {
        String id = scenario.approve(device, USER);
        reissuePermitToken.execute(USER, id);
        reissuePermitToken.execute(USER, id);
        SignedText delayed = scenario.response(device, id, 2, nonce(2));
        SignedText latest = scenario.response(device, id, 3, nonce(3));
        ApproveRentResult permitted = scenario.approve(USER, id, latest);
        Object lastPermitAt = scenario.request(id).get("last_permit_at");
        clock.advance(Duration.ofSeconds(1));

        assertRejected(id, delayed, RentalErrorCode.RNT_DEVICE_RESPONSE_INVALID);

        assertThat(fixture.count("permit_token WHERE issue_no = 2 AND permit_value IS NULL"))
                .isOne();
        assertThat(scenario.request(id))
                .containsEntry("status", "PENDING_UNLOCK")
                .containsEntry("last_permit_at", lastPermitAt);
        assertThat(scenario.approve(USER, id, latest).getPermit()).isEqualTo(permitted.getPermit());
    }

    @Test
    @DisplayName("D-RNT-03 첫 승인이 자리만 기록하고 멈췄으면 billing의 결과를 먼저 확인해 이어 간다")
    void continuesFromBillingResult() {
        String id = stoppedAfter("slot_result = 'TAKEN'");
        when(passes.findMarked(id)).thenReturn(Optional.of(true));

        ApproveRentResult result = scenario.approve(USER, id, scenario.response(device, id, 1, nonce(1)));

        assertThat(result.getResult()).isEqualTo(ApproveRentResult.Type.PERMIT_ISSUED);
        verify(slots, never()).occupy(any(), any());
        verify(passes, never()).mark(any(), any());
    }

    @Test
    @DisplayName("D-RNT-03 첫 승인이 자리를 기록하기 전에 멈췄고 billing에도 기록이 없으면 같은 번호로 처음부터 다시 부른다")
    void continuesFromStart() {
        String id = stoppedAfter("slot_result = NULL");

        ApproveRentResult result = scenario.approve(USER, id, scenario.response(device, id, 1, nonce(1)));

        assertThat(result.getResult()).isEqualTo(ApproveRentResult.Type.PERMIT_ISSUED);
        verify(slots).occupy(USER, id);
        verify(passes).mark(any(), eq(USER));
    }

    // ---- 이미 열림

    @Test
    @DisplayName("API-RNT-02·03 자리를 기록하기 전에 멈췄으면 토큰을 다시 주지 않고, 처음 토큰으로 다시 승인하면 이어진다")
    void continuesWithFirstToken() {
        String id = stoppedAfter("slot_result = NULL");
        assertThatThrownBy(() -> reissuePermitToken.execute(USER, id))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE));

        ApproveRentResult result = scenario.approve(USER, id, scenario.response(device, id, 1, nonce(2)));

        assertThat(result.getResult()).isEqualTo(ApproveRentResult.Type.PERMIT_ISSUED);
        assertThat(reissuePermitToken.execute(USER, id).issueNo()).isEqualTo(2);
    }

    @Test
    @DisplayName("R-RNT-03 자리는 잡았고 이용권 결과만 남지 않았으면 토큰을 다시 받아 이어 간다")
    void continuesWithReissuedToken() {
        String id = stoppedAfter("slot_result = 'TAKEN'");
        when(passes.findMarked(id)).thenReturn(Optional.of(true));

        assertThat(reissuePermitToken.execute(USER, id).issueNo()).isEqualTo(2);

        ApproveRentResult result = scenario.approve(USER, id, scenario.response(device, id, 2, nonce(2)));
        assertThat(result.getResult()).isEqualTo(ApproveRentResult.Type.PERMIT_ISSUED);
    }

    @Test
    @DisplayName("F-RNT-01 A2 단말 응답에 열림 기록이 있으면 허가값 없이 대여를 확정한다. 시도 마감이 지났어도 같다")
    void confirmsFromResponse() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofSeconds(70));

        ApproveRentResult result = scenario.approve(
                USER, id, scenario.executedResponse(device, id, "OPEN", unlockEvents(id, "OPEN_CONFIRMED")));

        assertThat(result.getResult()).isEqualTo(ApproveRentResult.Type.CONFIRMED);
        assertThat(result.getPermit()).isNull();
        assertThat(result.getSessionKey()).isNull();
        assertThat(Objects.requireNonNull(result.getRental()).startedAt()).isEqualTo(START);
        assertThat(result.getRental().dueAt()).isEqualTo(START.plusHours(1));
        assertThat(eventTypes()).containsExactly("EV-RNT-05", "EV-RNT-01");
    }

    @Test
    @DisplayName("F-RNT-01 A2, D-RNT-173 이미 확정된 대여면 쓸 수 없는 응답이 와도 확정으로 답한다")
    void answersConfirmed() {
        String id = scenario.approve(device, USER);
        scenario.approve(USER, id, scenario.executedResponse(device, id, "OPEN", unlockEvents(id, "OPEN_CONFIRMED")));

        ApproveRentResult result = scenario.approve(USER, id, new SignedText("AAAA", "AAAA"));

        assertThat(result.getResult()).isEqualTo(ApproveRentResult.Type.CONFIRMED);
        assertThat(fixture.count("rental")).isOne();
    }

    @Test
    @DisplayName("F-RNT-01 7단계, D-RNT-111 자리를 잡는 사이 LTE로 실패가 정해지면 허가값을 주지 않는다")
    void doesNotIssueAfterFailure() {
        String id = scenario.issueTicket(USER);
        doAnswer(call -> {
                    fixture.jdbc()
                            .sql("UPDATE rent_request SET status = 'FAILED', decision_basis = 'ADMIN',"
                                    + " fail_reason = 'ADMIN_FAILED', decided_at = approved_at")
                            .update();
                    return Optional.empty();
                })
                .when(passes)
                .mark(any(), any());

        assertRejected(id, scenario.response(device, id, 1, nonce(1)), RentalErrorCode.RNT_ATTEMPT_CLOSED);
        assertThat(fixture.count("permit_token WHERE permit_value IS NOT NULL")).isZero();
    }

    // ---- E5 시도권과 자격 다시 확인

    @Test
    @DisplayName("F-RNT-01 E5 시도권이 만료되면 응답을 쓸 수 없더라도 QR부터 다시 하라고 답한다")
    void rejectsExpiredTicket() {
        String id = scenario.issueTicket(USER);
        clock.advance(Duration.ofSeconds(60));

        assertRejected(id, new SignedText("AAAA", "AAAA"), RentalErrorCode.RNT_TICKET_EXPIRED);
        assertUntouched();
    }

    @Test
    @DisplayName("F-RNT-01 E5·A4 다른 QR로 대체된 시도권이면 거절한다")
    void rejectsReplacedTicket() {
        String id = scenario.issueTicket(USER);
        scenario.issueTicket(USER);

        assertRejected(id, scenario.response(device, id, 1, nonce(1)), RentalErrorCode.RNT_TICKET_EXPIRED);
        assertUntouched();
    }

    @Test
    @DisplayName("F-RNT-01 E5 사전 조회 뒤 운영 정책이 바뀌면 새 조건을 보게 거절한다")
    void rejectsChangedPolicy() {
        String id = scenario.issueTicket(USER);
        applyPolicyChange.execute(PolicyChange.deliver(policy("P2", 2, "2026-12-24T09:00:00+09:00", 300)));

        assertRejected(id, scenario.response(device, id, 1, nonce(1)), RentalErrorCode.RNT_TICKET_EXPIRED);
        assertUntouched();
    }

    @Test
    @DisplayName("F-RNT-01 E5 사전 조회 뒤 운영 정책이 없어지면 거절한다")
    void rejectsMissingPolicy() {
        String id = scenario.issueTicket(USER);
        fixture.jdbc().sql("DELETE FROM policy_copy").update();

        assertRejected(id, scenario.response(device, id, 1, nonce(1)), RentalErrorCode.RNT_POLICY_NOT_READY);
        assertUntouched();
    }

    @ParameterizedTest
    @CsvSource({"true,18000", "false,3600"})
    @DisplayName("D-RNT-180 선점한 뒤 정책 버전이 사본에서 지워지면 지금 정책의 도난 기준으로, 그것도 없으면 이용 시간만으로 허가값을 준다")
    void issuesWithoutPolicyVersion(boolean hasCurrent, int expectedSeconds) {
        String id = scenario.issueTicket(USER);
        when(slots.occupy(any(), any())).thenAnswer(call -> {
            fixture.jdbc().sql("DELETE FROM policy_copy").update();
            if (hasCurrent) {
                applyPolicyChange.execute(PolicyChange.deliver(policy("P0", 2, "2026-11-01T00:00:00+09:00", 200)));
            }
            return SlotAnswer.TAKEN;
        });

        ApproveRentResult result = scenario.approve(USER, id, scenario.response(device, id, 1, nonce(1)));

        assertThat(permit(result).get("sessionValidSeconds").asInt()).isEqualTo(expectedSeconds);
    }

    @Test
    @DisplayName("F-RNT-01 E5, API-RNT-03 신고로 자리를 비운 대여 요청은 시도 마감 전이라도 다시 승인하지 않는다")
    void rejectsReleasedRequest() {
        String id = scenario.approve(device, USER);
        reissuePermitToken.execute(USER, id);
        scenario.releaseByReport(id);

        assertRejected(id, scenario.response(device, id, 2, nonce(2)), RentalErrorCode.RNT_ATTEMPT_CLOSED);

        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
    }

    @Test
    @DisplayName("F-RNT-01 E5 사전 조회 뒤 지자체가 운영을 멈추면 거절한다")
    void rejectsPausedTenant() {
        String id = scenario.issueTicket(USER);
        applyTenantStatus.execute(tenantEvent("APPLY", 4, 4, "PAUSED", null));

        assertRejected(id, scenario.response(device, id, 1, nonce(1)), RentalErrorCode.RNT_TENANT_NOT_RENTABLE);
        assertUntouched();
    }

    @Test
    @DisplayName("F-RNT-01 E5 사전 조회 뒤 자전거에 사용 제한이 걸리면 거절한다")
    void rejectsRestrictedBike() {
        String id = scenario.issueTicket(USER);
        fixture.restrict(BIKE, "LTE_FAULT", null, 1);

        assertRejected(id, scenario.response(device, id, 1, nonce(1)), RentalErrorCode.RNT_BIKE_NOT_AVAILABLE);
        assertUntouched();
    }

    @Test
    @DisplayName("F-RNT-01 E5·P1 대여 요청의 시도 마감이 지나면 더 시도하지 못하고 해제 대기로 둔다")
    void rejectsAfterDeadline() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofSeconds(60));

        // 마감 전에 준 허가값을 단말이 실행했을 수 있어, 마감 뒤라도 토큰을 다시 받지 않은 응답은 실패의 근거가 아니다
        assertRejected(id, scenario.response(device, id, 1, nonce(2)), RentalErrorCode.RNT_ATTEMPT_CLOSED);
        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
    }

    // ---- E6, E7

    @Test
    @DisplayName("F-RNT-01 E6 다른 이용자가 먼저 선점했으면 거절한다")
    void rejectsTakenBike() {
        String late = scenario.issueTicket(OTHER_USER);
        String id = scenario.approve(device, USER);

        assertThatThrownBy(() -> scenario.approve(OTHER_USER, late, scenario.response(device, late, 1, nonce(9))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_BIKE_TAKEN));
        assertThat(fixture.texts("SELECT rent_request_id FROM rent_request")).containsExactly(id);
    }

    @Test
    @DisplayName("F-RNT-01 E7 대여가 없는데 열려 있는 자전거면 거절하고 무단 열림을 남긴다")
    void rejectsOpenBike() {
        String id = scenario.issueTicket(USER);

        assertRejected(
                id,
                scenario.response(device, id, 1, nonce(1), body -> body.put("lockState", "OPEN")),
                RentalErrorCode.RNT_UNAUTHORIZED_OPEN);
        assertUntouched();
        assertThat(fixture.row("SELECT * FROM anomaly"))
                .containsEntry("anomaly_type", "UNAUTHORIZED_OPEN")
                .containsEntry("bike_no", BIKE);
    }

    // ---- E8 자리와 이용권

    @ParameterizedTest
    @CsvSource({
        "WITHDRAW_LOCKED,RNT_WITHDRAWAL_IN_PROGRESS",
        "FEE_PENDING,RNT_FEE_PENDING",
        "ALREADY_RELEASED,RNT_ATTEMPT_CLOSED"
    })
    @DisplayName("F-RNT-01 E8 자리를 잡지 못하면 실패로 정하고 자전거를 되돌리며 두 해제를 모두 보낸다")
    void failsWithoutSlot(SlotRejection rejection, RentalErrorCode expected) {
        when(slots.occupy(any(), any())).thenReturn(new SlotAnswer(rejection, null));
        String id = scenario.issueTicket(USER);

        assertRejected(id, scenario.response(device, id, 1, nonce(1)), expected);

        assertFailed(id, "SLOT_REJECTED");
        assertThat(scenario.request(id)).containsEntry("slot_result", "REJECTED");
        verify(passes, never()).mark(any(), any());
    }

    @Test
    @DisplayName("F-RNT-01 E8, D-RNT-219 자리에 남은 것이 이 지역에서 이미 끝난 대여면 정리 중으로 답한다")
    void explainsOccupant() {
        fixture.addRental("001-R1", BIKE, USER, "ENDED");
        when(slots.occupy(any(), any()))
                .thenReturn(new SlotAnswer(SlotRejection.SLOT_OCCUPIED, new SlotHolder("001", "001-R1")));
        String id = scenario.issueTicket(USER);

        assertRejected(id, scenario.response(device, id, 1, nonce(1)), RentalErrorCode.RNT_RETURN_PROCESSING);
        assertFailed(id, "SLOT_REJECTED");
    }

    @ParameterizedTest
    @EnumSource(PassRejection.class)
    @DisplayName("F-RNT-01 E8 이용권을 표시하지 못하면 실패로 정하고 두 해제를 모두 보낸다")
    void failsWithoutPass(PassRejection rejection) {
        when(passes.mark(any(), any())).thenReturn(Optional.of(rejection));
        String id = scenario.issueTicket(USER);

        assertRejected(id, scenario.response(device, id, 1, nonce(1)), RentRejections.of(rejection));

        assertFailed(id, "PASS_REJECTED");
        assertThat(scenario.request(id))
                .containsEntry("slot_result", "TAKEN")
                .containsEntry("pass_mark_result", "REJECTED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-RNT-01 E8 응답을 받지 못했어도 상대는 처리했을 수 있어 두 해제를 모두 보낸다")
    void failsWithoutResponse(boolean isCentral) {
        if (isCentral) {
            when(slots.occupy(any(), any())).thenThrow(noResponse());
        } else {
            when(passes.mark(any(), any())).thenThrow(noResponse());
        }
        String id = scenario.issueTicket(USER);

        assertRejected(id, scenario.response(device, id, 1, nonce(1)), RentalErrorCode.RNT_DEPENDENCY_UNAVAILABLE);
        assertFailed(id, "CALL_TIMEOUT");
    }

    // ---- E9 쓸 수 없는 응답

    @Test
    @DisplayName("F-RNT-01 E9 서명, 번호, 난수, 임시 공개키가 맞지 않는 첫 승인은 400으로 거절하고 아무것도 잡지 않는다")
    void rejectsUnusableResponse() {
        String id = scenario.issueTicket(USER);
        TestDevice stranger = TestDevice.on(BIKE);
        String zeroKey = Base64.getEncoder().encodeToString(new byte[32]);
        List<SignedText> responses = new ArrayList<>();
        responses.add(scenario.response(stranger, id, 1, nonce(1)));
        responses.add(new SignedText("AAAA", "서명 아님"));
        responses.add(scenario.response(device, "001-0193d4e7-1da0-7fa4-a501-f4c7b1632099", 1, nonce(1)));
        responses.add(scenario.response(device, id, 2, nonce(1)));
        responses.add(scenario.response(device, id, 1, nonce(1), body -> body.put("bikeNo", "001-000002")));
        responses.add(scenario.response(device, id, 1, nonce(1), body -> body.put("purpose", "STATUS_CHECK")));
        responses.add(scenario.response(device, id, 1, nonce(1), body -> body.put("deviceNonce", null)));
        responses.add(scenario.response(device, id, 1, nonce(1), body -> body.put("deviceNonce", "AAAA")));
        responses.add(scenario.response(device, id, 1, nonce(1), body -> body.put("ephemeralPublicKey", null)));
        responses.add(scenario.response(device, id, 1, nonce(1), body -> body.put("ephemeralPublicKey", "AAAA")));
        responses.add(scenario.response(device, id, 1, nonce(1), body -> body.put("ephemeralPublicKey", zeroKey)));
        responses.add(scenario.response(device, id, 1, nonce(1), body -> body.remove("bootNo")));

        for (SignedText response : responses) {
            assertRejected(id, response, RentalErrorCode.RNT_DEVICE_RESPONSE_INVALID);
        }
        assertUntouched();

        // 거절한 뒤에도 시도 마감 전이면 같은 토큰으로 다시 승인할 수 있다
        assertThat(scenario.approve(USER, id, scenario.response(device, id, 1, nonce(1)))
                        .getResult())
                .isEqualTo(ApproveRentResult.Type.PERMIT_ISSUED);
    }

    @Test
    @DisplayName("F-RNT-01 E9 다시 승인할 때 쓸 수 없는 응답이면 대여 요청은 해제 대기로 둔다")
    void keepsPendingOnUnusableRetry() {
        String id = scenario.approve(device, USER);
        reissuePermitToken.execute(USER, id);

        assertRejected(
                id,
                scenario.response(device, id, 2, nonce(2), body -> body.put("ephemeralPublicKey", null)),
                RentalErrorCode.RNT_DEVICE_RESPONSE_INVALID);
        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
    }

    @Test
    @DisplayName("API-RNT-03 본인의 시도권도 대여 요청도 아니면 없는 요청, 다른 지역의 번호면 403으로 답한다")
    void rejectsNotOwned() {
        assertRejected(
                "002-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                new SignedText("AAAA", "AAAA"),
                RentalErrorCode.RNT_TENANT_MISMATCH);
        String ticket = scenario.issueTicket(OTHER_USER);
        assertRejected(
                ticket, scenario.response(device, ticket, 1, nonce(1)), RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND);

        String id = scenario.approve(device, OTHER_USER);
        assertRejected(id, scenario.response(device, id, 1, nonce(1)), RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND);
    }

    // ---- E10 ~ E12

    @Test
    @DisplayName("F-RNT-01 E10 센서 오류로 실행한 응답이면 다시 열 수 없다고 답하고 해제 대기와 이상 건을 남긴다")
    void rejectsSensorError() {
        String id = scenario.approve(device, USER);

        assertRejected(
                id,
                scenario.executedResponse(device, id, "OPEN", unlockEvents(id, "SENSOR_ERROR")),
                RentalErrorCode.RNT_ATTEMPT_CLOSED);

        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
        assertThat(fixture.texts("SELECT anomaly_type FROM anomaly")).containsExactly("SENSOR_ERROR");
    }

    @Test
    @DisplayName("F-RNT-01 E10, R-RNT-05 다시 받은 토큰의 응답에 실행만 있고 잠겨 있으면 미실행으로 증명되어 실패로 정한다")
    void failsExecutedButLocked() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofSeconds(20));
        reissuePermitToken.execute(USER, id);
        List<Map<String, Object>> executed = List.of(
                TestEvent.of(1, "UNLOCK_EXEC", id, id, BOOT, scenario.elapsed()).body());

        assertRejected(
                id,
                scenario.response(device, id, 2, nonce(2), body -> {
                    body.put("deviceNonce", null);
                    body.put("ephemeralPublicKey", null);
                    body.put("recentEvents", executed);
                }),
                RentalErrorCode.RNT_ATTEMPT_CLOSED);

        assertFailed(id, "NOT_EXECUTED");
    }

    @Test
    @DisplayName("F-RNT-01 E11 신고로 자리를 비운 요청의 열림인데 중앙 rental이 답하지 않으면 확정하지 않고 거절한다")
    void defersReleasedRequest() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), anyInt())).thenThrow(noResponse());

        assertRejected(
                id,
                scenario.executedResponse(device, id, "OPEN", unlockEvents(id, "OPEN_CONFIRMED")),
                RentalErrorCode.RNT_ATTEMPT_CLOSED);

        assertThat(scenario.request(id))
                .containsEntry("status", "PENDING_UNLOCK")
                .containsEntry("slot_seq", 3);
        // 실행 사건은 기록하고, 확정을 미룬 결과 사건은 저장하지 않아 다시 오게 한다
        assertThat(fixture.texts("SELECT event_type FROM device_event")).containsExactly("UNLOCK_EXEC");
        assertThat(eventTypes()).containsExactly("EV-RNT-05", "EV-RNT-11");
    }

    @Test
    @DisplayName("F-RNT-01 E11 실패로 끝난 요청의 열림인데 중앙 rental이 답하지 않아도 확정하지 않고 거절한다")
    void defersFailedRequest() {
        String id = failedRequest();
        when(slots.reoccupy(any(), any(), anyInt())).thenThrow(noResponse());

        assertRejected(
                id,
                scenario.executedResponse(device, id, "OPEN", unlockEvents(id, "OPEN_CONFIRMED")),
                RentalErrorCode.RNT_ATTEMPT_CLOSED);

        // 실패하면서 보낸 해제가 1, 다시 잡으려던 자리가 2, 응답이 없어 보낸 해제가 3
        assertThat(scenario.request(id)).containsEntry("status", "FAILED").containsEntry("slot_seq", 3);
        assertThat(fixture.count("rental")).isZero();
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-01 E11, D-RNT-211 답을 기다리는 사이 두 번 바뀌면 자리 해제 없이 거절한다")
    void rejectsWhenChangedTwice() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);
        when(slots.reoccupy(any(), any(), anyInt())).thenAnswer(call -> {
            fixture.jdbc()
                    .sql("UPDATE rent_request SET slot_seq = slot_seq + 1")
                    .update();
            return SlotAnswer.TAKEN;
        });

        assertRejected(
                id,
                scenario.executedResponse(device, id, "OPEN", unlockEvents(id, "OPEN_CONFIRMED")),
                RentalErrorCode.RNT_ATTEMPT_CLOSED);

        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
        assertThat(eventTypes()).doesNotContain("EV-RNT-11");
    }

    @Test
    @DisplayName("F-RNT-01 E12 함께 보낸 봉인된 기록의 확정을 미뤄도 이 승인은 이어 간다")
    void continuesDespiteDeferredSealedRecords() {
        String previous = failedRequest();
        when(slots.reoccupy(any(), eq(previous), anyInt())).thenThrow(noResponse());
        String id = scenario.issueTicket(OTHER_USER);
        SignedText sealed = device.sealed(TestEvent.of(1, "UNLOCK_RESULT", previous, previous, BOOT, scenario.elapsed())
                .withContent("deviceNonce", nonce(1)));

        ApproveRentResult result = scenario.approve(OTHER_USER, id, scenario.response(device, id, 1, nonce(5)), sealed);

        assertThat(result.getResult()).isEqualTo(ApproveRentResult.Type.PERMIT_ISSUED);
        assertThat(scenario.request(previous)).containsEntry("status", "FAILED");
        assertThat(fixture.count("device_event")).isZero();
    }

    @Test
    @DisplayName("D-RNT-173 승인을 거절해도 봉인된 기록으로 확정한 앞 대여는 되돌리지 않는다")
    void keepsAppliedEvidence() {
        String previous = failedRequest();
        String id = scenario.issueTicket(OTHER_USER);
        SignedText sealed = device.sealed(TestEvent.of(1, "UNLOCK_RESULT", previous, previous, BOOT, scenario.elapsed())
                .withContent("deviceNonce", nonce(1)));

        assertThatThrownBy(() -> scenario.approve(OTHER_USER, id, scenario.response(device, id, 1, nonce(5)), sealed))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_BIKE_TAKEN));

        assertThat(scenario.request(previous)).containsEntry("status", "CONFIRMED");
        assertThat(fixture.count("rental")).isOne();
    }

    /** 허가값을 받았지만 관리자가 실패로 정한 요청. 자전거는 대기로 돌아갔다. */
    private String failedRequest() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        return id;
    }

    /** 자전거를 선점하고 {@code result}까지만 기록한 채 서버가 멈춘 요청 */
    private String stoppedAfter(String result) {
        String id = scenario.approve(device, USER);
        fixture.jdbc()
                .sql("UPDATE rent_request SET slot_result = NULL, pass_mark_result = NULL, last_permit_at = NULL,"
                        + " session_key_enc = NULL")
                .update();
        fixture.jdbc().sql("UPDATE rent_request SET " + result).update();
        fixture.jdbc()
                .sql("UPDATE permit_token SET device_nonce = NULL, permit_issued_at = NULL, permit_value = NULL")
                .update();
        reset(slots, passes);
        when(slots.occupy(any(), any())).thenReturn(SlotAnswer.TAKEN);
        when(passes.findMarked(any())).thenReturn(Optional.empty());
        when(passes.mark(any(), any())).thenReturn(Optional.empty());
        return id;
    }

    private List<Map<String, Object>> unlockEvents(String id, String result) {
        return List.of(
                TestEvent.of(1, "UNLOCK_EXEC", id, id, BOOT, scenario.elapsed())
                        .withContent("deviceNonce", nonce(1))
                        .body(),
                TestEvent.of(2, "UNLOCK_RESULT", id, id, BOOT, scenario.elapsed())
                        .withContent("result", result)
                        .withContent("deviceNonce", nonce(1))
                        .body());
    }

    private void assertRejected(String id, SignedText response, RentalErrorCode expected) {
        assertThatThrownBy(() -> scenario.approve(USER, id, response))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private void assertUntouched() {
        assertThat(fixture.count("rent_request")).isZero();
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("usage_status", "IDLE");
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("stock_seq", 1L);
        assertThat(eventTypes()).doesNotContain("EV-RNT-05", "EV-RNT-11", "EV-RNT-08");
        verify(slots, never()).occupy(any(), any());
        verify(passes, never()).mark(any(), any());
    }

    private void assertFailed(String id, String reason) {
        assertThat(scenario.request(id))
                .containsEntry("status", "FAILED")
                .containsEntry("fail_reason", reason)
                .containsEntry("session_key_enc", null);
        assertThat(fixture.row("SELECT * FROM bike_usage"))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", STATION)
                .containsEntry("rent_request_id", null);
        assertStock(1);
        assertThat(eventTypes()).containsExactlyInAnyOrder("EV-RNT-05", "EV-RNT-05", "EV-RNT-11", "EV-RNT-08");
    }

    private void assertStock(int availableCount) {
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", availableCount);
    }

    private List<String> eventTypes() {
        return OutboxEvents.all(fixture.jdbc()).stream()
                .map(OutboxEvents.Saved::eventType)
                .toList();
    }

    private static JsonNode permit(ApproveRentResult result) {
        return json(new String(
                Base64.getDecoder()
                        .decode(Objects.requireNonNull(result.getPermit()).signedPayload()),
                StandardCharsets.UTF_8));
    }
}
