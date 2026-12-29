package com.moduta.rental.central.infra.event.consume;

import static com.moduta.rental.central.CentralFixture.LATER_REQUEST;
import static com.moduta.rental.central.CentralFixture.REQUEST;
import static com.moduta.rental.central.CentralFixture.REQUESTED_AT;
import static com.moduta.rental.central.CentralFixture.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.CentralTest;
import com.moduta.rental.central.application.withdrawal.LockWithdrawal;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalCommand;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CentralTest
class WithdrawalEventHandlerTest {

    private static final String SEOUL_RIDE = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String OTHER_REGION_RIDE = "002-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private static final String OTHER_USER_RIDE = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003";
    private static final String OTHER_USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632041";

    @Autowired
    WithdrawalCanceledHandler canceledHandler;

    @Autowired
    WithdrawalConfirmedHandler confirmedHandler;

    @Autowired
    LockWithdrawal lockWithdrawal;

    @Autowired
    CentralFixture fixture;

    @Test
    @DisplayName("EV-ACC-03 번호가 같은 잠금을 풀고, 두 번 와도 결과가 같다")
    void releasesLock() {
        lock(REQUEST, REQUESTED_AT);

        canceledHandler.handle(canceled(REQUEST));
        canceledHandler.handle(canceled(REQUEST));

        assertThat(fixture.slot(USER))
                .containsEntry("slot_status", "EMPTY")
                .containsEntry("withdrawal_request_id", null);
        assertThat(fixture.lock(REQUEST)).containsEntry("status", "RELEASED");
    }

    @Test
    @DisplayName("F-RNT-27 해제: 앞 탈퇴 요청의 늦은 취소는 새 요청의 잠금을 풀지 않는다")
    void keepsOtherLock() {
        lock(REQUEST, REQUESTED_AT);
        lock(LATER_REQUEST, REQUESTED_AT.plusDays(1));

        canceledHandler.handle(canceled(REQUEST));

        assertThat(fixture.slot(USER))
                .containsEntry("slot_status", "WITHDRAW_LOCKED")
                .containsEntry("withdrawal_request_id", LATER_REQUEST);
        assertThat(fixture.lock(LATER_REQUEST)).containsEntry("status", "LOCKED");
    }

    @Test
    @DisplayName("F-RNT-27 해제: 대여가 차지한 자리는 비우지 않는다")
    void keepsOccupiedSlot() {
        fixture.occupySlot(USER);

        canceledHandler.handle(canceled(REQUEST));

        assertThat(fixture.slot(USER)).containsEntry("slot_status", "OCCUPIED");
        assertThat(fixture.lock(REQUEST)).containsEntry("status", "RELEASED").containsEntry("accepted_at", null);
    }

    @Test
    @DisplayName("EV-ACC-04 잠금을 유지한 채 확정하고, 그 회원의 모든 지자체 내역에서 회원 번호만 지운다")
    void confirmsWithdrawal() {
        fixture.addRide(SEOUL_RIDE, USER);
        fixture.addRide(OTHER_REGION_RIDE, USER);
        fixture.addRide(OTHER_USER_RIDE, OTHER_USER);
        lock(REQUEST, REQUESTED_AT);

        confirmedHandler.handle(confirmed(REQUEST));
        Object unlinkedAt = fixture.ride(SEOUL_RIDE).get("unlinked_at");
        confirmedHandler.handle(confirmed(REQUEST));

        assertThat(fixture.lock(REQUEST)).containsEntry("status", "CONFIRMED");
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "WITHDRAW_LOCKED");
        assertThat(unlinkedAt).isNotNull();
        assertThat(fixture.ride(SEOUL_RIDE))
                .containsEntry("user_id", null)
                .containsEntry("unlinked_at", unlinkedAt)
                .containsEntry("fee_amount", 1000)
                .containsEntry("end_reason", "RETURNED");
        assertThat(fixture.ride(OTHER_REGION_RIDE)).containsEntry("user_id", null);
        assertThat(fixture.ride(OTHER_USER_RIDE)).containsEntry("user_id", OTHER_USER);
    }

    @Test
    @DisplayName("EV-ACC-03 확정된 뒤에 온 같은 번호의 취소는 무시한다")
    void ignoresCancelAfterConfirm() {
        lock(REQUEST, REQUESTED_AT);
        confirmedHandler.handle(confirmed(REQUEST));

        canceledHandler.handle(canceled(REQUEST));

        assertThat(fixture.lock(REQUEST)).containsEntry("status", "CONFIRMED");
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "WITHDRAW_LOCKED");
    }

    @Test
    @DisplayName("F-RNT-27 E3 걸려 있는 잠금이 없는 탈퇴 확정은 아무것도 바꾸지 않고 오류로 끝낸다(D-RNT-207)")
    void failsWithoutLock() {
        fixture.addRide(SEOUL_RIDE, USER);

        assertThatIllegalStateException().isThrownBy(() -> confirmedHandler.handle(confirmed(REQUEST)));
        assertThat(fixture.count("withdrawal_lock")).isZero();

        lock(REQUEST, REQUESTED_AT);
        canceledHandler.handle(canceled(REQUEST));
        assertThatIllegalStateException().isThrownBy(() -> confirmedHandler.handle(confirmed(REQUEST)));

        assertThat(fixture.lock(REQUEST)).containsEntry("status", "RELEASED");
        assertThat(fixture.ride(SEOUL_RIDE)).containsEntry("user_id", USER);
    }

    @Test
    @DisplayName("EV-ACC-03·04 필수값이 없으면 다시 시도하지 않고 실패 토픽으로 보낸다")
    void rejectsMissingField() {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> canceledHandler.handle(
                        EventEnvelopes.of("EV-ACC-03", null, "{\"userId\":\"%s\"}".formatted(USER))));
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> confirmedHandler.handle(
                        EventEnvelopes.of("EV-ACC-04", null, "{\"withdrawalRequestId\":\"%s\"}".formatted(REQUEST))));
    }

    private static EventEnvelope canceled(String requestId) {
        return EventEnvelopes.of(
                "EV-ACC-03", null, "{\"userId\":\"%s\",\"withdrawalRequestId\":\"%s\"}".formatted(USER, requestId));
    }

    private static EventEnvelope confirmed(String requestId) {
        return EventEnvelopes.of("EV-ACC-04", null, """
                {"userId":"%s","withdrawalRequestId":"%s","confirmedAt":"2026-12-19T18:00:04+09:00"}
                """.formatted(USER, requestId));
    }

    private void lock(String requestId, OffsetDateTime requestedAt) {
        lockWithdrawal.execute(LockWithdrawalCommand.builder()
                .userId(USER)
                .withdrawalRequestId(requestId)
                .requestedAt(requestedAt)
                .build());
    }
}
