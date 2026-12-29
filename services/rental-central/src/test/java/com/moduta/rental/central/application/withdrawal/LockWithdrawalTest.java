package com.moduta.rental.central.application.withdrawal;

import static com.moduta.rental.central.CentralFixture.LATER_REQUEST;
import static com.moduta.rental.central.CentralFixture.REQUEST;
import static com.moduta.rental.central.CentralFixture.REQUESTED_AT;
import static com.moduta.rental.central.CentralFixture.USER;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.CentralTest;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalResult;
import com.moduta.rental.central.domain.withdrawal.LockRejectCode;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CentralTest
class LockWithdrawalTest {

    @Autowired
    LockWithdrawal lockWithdrawal;

    @Autowired
    ReleaseWithdrawal releaseWithdrawal;

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    CentralFixture fixture;

    @Test
    @DisplayName("F-RNT-27 잠금: 한 번도 대여하지 않은 회원도 잠그고, 같은 요청 번호로 다시 오면 처음 잠근 시각을 돌려준다")
    void locks() {
        LockWithdrawalResult first = lock(REQUEST, REQUESTED_AT);
        LockWithdrawalResult again = lock(REQUEST, REQUESTED_AT);

        assertThat(first.rejectCode()).isNull();
        assertThat(first.lockedAt()).isNotNull();
        assertThat(again.lockedAt()).isAtSameInstantAs(first.lockedAt());
        assertThat(fixture.slot(USER))
                .containsEntry("slot_status", "WITHDRAW_LOCKED")
                .containsEntry("withdrawal_request_id", REQUEST);
        assertThat(fixture.lock(REQUEST)).containsEntry("status", "LOCKED");
        assertThat(fixture.count("withdrawal_lock")).isOne();
    }

    @Test
    @DisplayName("F-RNT-27 E1 진행 중인 대여 요청이나 대여가 있으면 '대여 중'으로 거절하고 자리와 기록을 바꾸지 않는다(D-RNT-204)")
    void rejectsWhileRenting() {
        fixture.occupySlot(USER);

        assertThat(lock(REQUEST, REQUESTED_AT).rejectCode()).isEqualTo(LockRejectCode.RENTAL_IN_PROGRESS);

        assertThat(fixture.slot(USER)).containsEntry("slot_status", "OCCUPIED");
        assertThat(fixture.count("withdrawal_lock")).isZero();
    }

    @Test
    @DisplayName("F-RNT-27 E1 반영 대기 요금이 있으면 거절하고, 요금이 반영된 뒤 같은 번호로 다시 오면 잠근다")
    void rejectsWhileFeePending() {
        fixture.addBlockingFee(USER);
        assertThat(lock(REQUEST, REQUESTED_AT).rejectCode()).isEqualTo(LockRejectCode.FEE_PENDING);
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");

        fixture.jdbc()
                .sql("UPDATE rental_fee_state SET is_blocking = false, applied_revision = 1, cleared_at = now()")
                .update();

        assertThat(lock(REQUEST, REQUESTED_AT).rejectCode()).isNull();
    }

    @Test
    @DisplayName("F-RNT-27 E2 해제가 먼저 온 요청 번호의 늦은 잠금은 거절한다")
    void rejectsReleased() {
        releaseWithdrawal.execute(USER, REQUEST);

        assertThat(lock(REQUEST, REQUESTED_AT).rejectCode()).isEqualTo(LockRejectCode.ALREADY_RELEASED);
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
    }

    @Test
    @DisplayName("D-RNT-205 나중에 접수한 새 탈퇴 요청이 오면 앞 잠금을 해제로 닫고 새 요청으로 잠근다")
    void replacesEarlierLock() {
        lock(REQUEST, REQUESTED_AT);

        assertThat(lock(LATER_REQUEST, REQUESTED_AT.plusDays(1)).rejectCode()).isNull();

        assertThat(fixture.lock(REQUEST)).containsEntry("status", "RELEASED");
        assertThat(fixture.lock(LATER_REQUEST)).containsEntry("status", "LOCKED");
        assertThat(fixture.slot(USER)).containsEntry("withdrawal_request_id", LATER_REQUEST);
    }

    @Test
    @DisplayName("D-RNT-205 새 탈퇴 요청을 거절할 때는 앞 잠금을 바꾸지 않는다")
    void keepsLockWhenRejected() {
        lock(REQUEST, REQUESTED_AT);
        fixture.addBlockingFee(USER);

        assertThat(lock(LATER_REQUEST, REQUESTED_AT.plusDays(1)).rejectCode()).isEqualTo(LockRejectCode.FEE_PENDING);

        assertThat(fixture.lock(REQUEST)).containsEntry("status", "LOCKED");
        assertThat(fixture.slot(USER)).containsEntry("withdrawal_request_id", REQUEST);
    }

    @Test
    @DisplayName("F-RNT-27 E2 나중에 접수한 요청이 기록된 뒤에 온 앞 요청의 잠금은, 뒤 요청이 풀렸어도 거절한다")
    void rejectsEarlierRequest() {
        lock(LATER_REQUEST, REQUESTED_AT.plusDays(1));

        assertThat(lock(REQUEST, REQUESTED_AT).rejectCode()).isEqualTo(LockRejectCode.ALREADY_RELEASED);
        assertThat(fixture.slot(USER)).containsEntry("withdrawal_request_id", LATER_REQUEST);

        releaseWithdrawal.execute(USER, LATER_REQUEST);
        assertThat(lock(REQUEST, REQUESTED_AT).rejectCode()).isEqualTo(LockRejectCode.ALREADY_RELEASED);
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
    }

    @Test
    @DisplayName("F-RNT-27 확정된 요청 번호로 다시 오면 잠근 결과를 돌려주고 확정을 되돌리지 않는다")
    void keepsConfirmed() {
        LockWithdrawalResult first = lock(REQUEST, REQUESTED_AT);
        confirmWithdrawal.execute(USER, REQUEST, REQUESTED_AT.plusMinutes(1));

        assertThat(lock(REQUEST, REQUESTED_AT).lockedAt()).isAtSameInstantAs(first.lockedAt());
        assertThat(lock(LATER_REQUEST, REQUESTED_AT.plusDays(1)).rejectCode())
                .isEqualTo(LockRejectCode.ALREADY_RELEASED);
        assertThat(fixture.lock(REQUEST)).containsEntry("status", "CONFIRMED");
        assertThat(fixture.slot(USER)).containsEntry("withdrawal_request_id", REQUEST);
    }

    private LockWithdrawalResult lock(String requestId, OffsetDateTime requestedAt) {
        return lockWithdrawal.execute(LockWithdrawalCommand.builder()
                .userId(USER)
                .withdrawalRequestId(requestId)
                .requestedAt(requestedAt)
                .build());
    }
}
