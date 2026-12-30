package com.moduta.rental.central.infra.event.consume;

import static com.moduta.rental.central.CentralFixture.REQUEST;
import static com.moduta.rental.central.CentralFixture.REQUESTED_AT;
import static com.moduta.rental.central.CentralFixture.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.CentralTest;
import com.moduta.rental.central.application.withdrawal.ConfirmWithdrawal;
import com.moduta.rental.central.application.withdrawal.LockWithdrawal;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

@CentralTest
class SlotEventHandlerTest {

    private static final String RENT = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";

    /** API 명세서 4.10의 예시 */
    private static final String RELEASED = """
            {"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040",
             "rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","releaseReason":"RENTAL_ENDED","slotSeq":0,
             "feeRevision":1,"feeAmount":1000,"releasedAt":"2026-12-19T15:20:45+09:00"}""";

    /** API 명세서 4.2의 예시 */
    private static final String FEE_CONFIRMED = """
            {"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
             "rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
             "userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","passId":"0193d4e7-1da0-7fa4-a501-f4c7b1632010",
             "feeRevision":1,"amount":1000,"endReason":"RETURNED","startedAt":"2026-12-19T14:00:12+09:00",
             "endedAt":"2026-12-19T15:20:40+09:00","returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
             "isNoCharge":false,"correctionCause":null,"policyVersion":"0193d4e7-1da0-7fa4-a501-f4c7b1632070"}""";

    /** Billing API 명세서 4.1의 필드 */
    private static final String CHARGE_APPLIED = """
            {"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","revision":1,
             "userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","result":"APPLIED","amount":1000,
             "processedAt":"2026-12-19T15:20:46+09:00"}""";

    @Autowired
    SlotReleasedHandler releasedHandler;

    @Autowired
    FeeConfirmedHandler feeHandler;

    @Autowired
    ChargeProcessedHandler chargeHandler;

    @Autowired
    LockWithdrawal lockWithdrawal;

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    CentralFixture fixture;

    @Test
    @DisplayName("EV-RNT-11 대여 종료로 자리를 비우고 요금으로 막은 뒤, EV-BIL-01 반영 완료로 푼다")
    void releasesThenApplies() {
        fixture.occupySlot(USER);

        releasedHandler.handle(released(RELEASED));

        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
        assertThat(fixture.release(RENT, 0))
                .containsEntry("tenant_id", "001")
                .containsEntry("was_occupied", true)
                .containsEntry("fee_amount", 1000);
        assertThat(fixture.feeState(RENT)).containsEntry("is_blocking", true).containsEntry("cleared_at", null);

        chargeHandler.handle(charge(CHARGE_APPLIED));

        assertThat(fixture.feeState(RENT))
                .containsEntry("is_blocking", false)
                .containsEntry("applied_revision", 1)
                .doesNotContainEntry("cleared_at", null);
    }

    @Test
    @DisplayName("EV-RNT-11 실패 확정과 신고의 해제는 요금 없이 받는다")
    void releasesWithoutFee() {
        fixture.occupySlot(USER);

        releasedHandler.handle(released("""
                {"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040",
                 "rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","releaseReason":"REPORT_RELEASED",
                 "slotSeq":2,"feeRevision":null,"feeAmount":null,"releasedAt":"2026-12-19T15:20:45+09:00"}"""));

        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
        assertThat(fixture.release(RENT, 2)).containsEntry("release_reason", "REPORT_RELEASED");
        assertThat(fixture.count("rental_fee_state")).isZero();
    }

    @ParameterizedTest
    @CsvSource({
        "'\"feeAmount\":1000', '\"feeAmount\":null'",
        "'\"feeRevision\":1', '\"feeRevision\":null'",
        "'\"feeRevision\":1', '\"feeRevision\":0'",
        "'\"feeAmount\":1000', '\"feeAmount\":-1'",
        "'\"slotSeq\":0', '\"slotSeq\":-1'",
        "'\"slotSeq\":0', '\"slotSeq\":null'",
        "'\"slotSeq\":0', '\"slotSeq\":0.5'",
        "RENTAL_ENDED, REQUEST_FAILED",
        "RENTAL_ENDED, UNKNOWN",
        "'\"userId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632040\"', '\"userId\":null'",
        "'\"rentRequestId\":\"001-', '\"rentRequestId\":\"002-'"
    })
    @DisplayName("EV-RNT-11 계약과 다른 값은 실패 토픽으로 보내고 자리를 바꾸지 않는다")
    void rejectsBrokenRelease(String field, String broken) {
        fixture.occupySlot(USER);
        assertThat(RELEASED).contains(field);

        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> releasedHandler.handle(released(RELEASED.replace(field, broken))));

        assertThat(fixture.slot(USER)).containsEntry("slot_status", "OCCUPIED");
        assertThat(fixture.count("slot_release")).isZero();
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 5: 끝난 뒤에 확정된 첫 요금(차수 1)이 오면 새 대여를 막고 이용 내역에도 반영한다")
    void blocksOnDeferredFirstFee() {
        fixture.occupySlot(USER);
        releasedHandler.handle(released(RELEASED.replace("\"feeRevision\":1,\"feeAmount\":1000,", "")));
        assertThat(fixture.count("rental_fee_state")).isZero();

        feeHandler.handle(fee(FEE_CONFIRMED));

        assertThat(fixture.feeState(RENT))
                .containsEntry("user_id", USER)
                .containsEntry("first_amount", 1000)
                .containsEntry("is_blocking", true);
        assertThat(fixture.ride(RENT)).containsEntry("fee_revision", 1).containsEntry("fee_amount", 1000);
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 5: 첫 요금과 자리 해제가 어느 순서로 두 번씩 와도 막는 요금은 한 건이다")
    void registersFirstFeeOnce() {
        fixture.occupySlot(USER);

        feeHandler.handle(fee(FEE_CONFIRMED));
        Object registeredAt = fixture.feeState(RENT).get("registered_at");
        releasedHandler.handle(released(RELEASED));
        feeHandler.handle(fee(FEE_CONFIRMED));
        releasedHandler.handle(released(RELEASED));

        assertThat(fixture.count("rental_fee_state")).isOne();
        assertThat(fixture.feeState(RENT))
                .containsEntry("is_blocking", true)
                .containsEntry("registered_at", registeredAt);
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 5: 반영을 마친 첫 요금이 다시 와도 새 대여를 다시 막지 않는다")
    void doesNotBlockAgain() {
        feeHandler.handle(fee(FEE_CONFIRMED));
        chargeHandler.handle(charge(CHARGE_APPLIED));

        feeHandler.handle(fee(FEE_CONFIRMED));

        assertThat(fixture.feeState(RENT)).containsEntry("is_blocking", false);
    }

    @Test
    @DisplayName("F-RNT-33 E5 반영 완료가 첫 요금 확정보다 먼저 와도 새 대여를 막지 않는다")
    void doesNotBlockFeeAppliedFirst() {
        chargeHandler.handle(charge(CHARGE_APPLIED));

        feeHandler.handle(fee(FEE_CONFIRMED));

        assertThat(fixture.feeState(RENT))
                .containsEntry("user_id", USER)
                .containsEntry("first_amount", 1000)
                .containsEntry("applied_revision", 1)
                .containsEntry("is_blocking", false);
    }

    @Test
    @DisplayName("D-RNT-113 정정(차수 2 이상)은 새 대여를 막지도 풀지도 않고 이용 내역에만 반영한다")
    void ignoresCorrection() {
        String correction = FEE_CONFIRMED
                .replace("\"feeRevision\":1", "\"feeRevision\":2")
                .replace("\"amount\":1000", "\"amount\":500");

        feeHandler.handle(fee(correction));
        assertThat(fixture.count("rental_fee_state")).isZero();

        releasedHandler.handle(released(RELEASED));
        feeHandler.handle(fee(correction));
        assertThat(fixture.feeState(RENT)).containsEntry("is_blocking", true).containsEntry("first_amount", 1000);
        assertThat(fixture.ride(RENT)).containsEntry("fee_revision", 2).containsEntry("fee_amount", 500);
    }

    @Test
    @DisplayName("D-RNT-184 회원 번호를 지운 대여의 첫 요금은 막을 회원이 없어 이용 내역에만 반영한다")
    void ignoresFeeWithoutUser() {
        feeHandler.handle(
                fee(FEE_CONFIRMED.replace("\"userId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632040\"", "\"userId\":null")));

        assertThat(fixture.count("rental_fee_state")).isZero();
        assertThat(fixture.count("user_slot")).isZero();
        assertThat(fixture.ride(RENT)).containsEntry("fee_amount", 1000);
    }

    @Test
    @DisplayName("D-RNT-206 탈퇴 확정 전에 보낸 첫 요금이 늦게 오면 막는 요금을 두지 않는다")
    void ignoresFeeOfWithdrawnUser() {
        lockWithdrawal.execute(LockWithdrawalCommand.builder()
                .userId(USER)
                .withdrawalRequestId(REQUEST)
                .requestedAt(REQUESTED_AT)
                .build());
        confirmWithdrawal.execute(USER, REQUEST, REQUESTED_AT.plusHours(1));

        feeHandler.handle(fee(FEE_CONFIRMED));

        assertThat(fixture.count("rental_fee_state")).isZero();
    }

    @Test
    @DisplayName("F-RNT-33 E6 모르는 대여의 반영 완료는 가장 큰 차수만 적는다")
    void recordsUnknownRental() {
        chargeHandler.handle(charge(CHARGE_APPLIED.replace("\"revision\":1", "\"revision\":2")));
        chargeHandler.handle(charge(CHARGE_APPLIED));

        assertThat(fixture.feeState(RENT))
                .containsEntry("tenant_id", "001")
                .containsEntry("user_id", null)
                .containsEntry("first_amount", null)
                .containsEntry("applied_revision", 2)
                .containsEntry("is_blocking", false)
                .containsEntry("cleared_at", null);
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 6: 첫 요금의 결과를 못 받았어도 정정한 차수의 반영 완료로 푼다")
    void clearsByLaterRevision() {
        fixture.occupySlot(USER);
        releasedHandler.handle(released(RELEASED));

        chargeHandler.handle(charge(CHARGE_APPLIED.replace("\"revision\":1", "\"revision\":2")));

        assertThat(fixture.feeState(RENT)).containsEntry("is_blocking", false).containsEntry("applied_revision", 2);
    }

    @Test
    @DisplayName("D-RNT-74 최종 거절은 막고 있는 요금을 풀지 않고, 모르는 대여면 아무것도 적지 않는다")
    void ignoresRejectedCharge() {
        String rejected = CHARGE_APPLIED.replace("\"APPLIED\"", "\"REJECTED\",\"rejectReason\":\"NOT_THEFT_CHARGE\"");

        chargeHandler.handle(charge(rejected));
        assertThat(fixture.count("rental_fee_state")).isZero();

        fixture.occupySlot(USER);
        releasedHandler.handle(released(RELEASED));
        chargeHandler.handle(charge(rejected.replace("\"revision\":1", "\"revision\":2")));
        assertThat(fixture.feeState(RENT)).containsEntry("is_blocking", true).containsEntry("applied_revision", null);
    }

    @ParameterizedTest
    @CsvSource({
        "'\"revision\":1', '\"revision\":0'",
        "'\"revision\":1', '\"revision\":null'",
        "'\"revision\":1', '\"revision\":1.5'",
        "APPLIED, DONE",
        "'\"result\":\"APPLIED\"', '\"result\":null'"
    })
    @DisplayName("EV-BIL-01 계약과 다른 값은 실패 토픽으로 보낸다")
    void rejectsBrokenCharge(String field, String broken) {
        assertThat(CHARGE_APPLIED).contains(field);

        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> chargeHandler.handle(charge(CHARGE_APPLIED.replace(field, broken))));

        assertThat(fixture.count("rental_fee_state")).isZero();
    }

    @Test
    @DisplayName("EV-BIL-01 봉투와 대여 번호의 지자체가 다르면 실패 토픽으로 보낸다")
    void rejectsChargeOfOtherTenant() {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> chargeHandler.handle(EventEnvelopes.of("EV-BIL-01", "002", CHARGE_APPLIED)));

        assertThat(fixture.count("rental_fee_state")).isZero();
    }

    private static EventEnvelope released(String payload) {
        return EventEnvelopes.of("EV-RNT-11", "001", payload);
    }

    private static EventEnvelope fee(String payload) {
        return EventEnvelopes.of("EV-RNT-02", "001", payload);
    }

    private static EventEnvelope charge(String payload) {
        return EventEnvelopes.of("EV-BIL-01", "001", payload);
    }
}
