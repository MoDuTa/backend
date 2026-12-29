package com.moduta.rental.central.application.withdrawal;

import static com.moduta.rental.central.CentralFixture.LATER_REQUEST;
import static com.moduta.rental.central.CentralFixture.REQUEST;
import static com.moduta.rental.central.CentralFixture.REQUESTED_AT;
import static com.moduta.rental.central.CentralFixture.USER;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.CentralTest;
import com.moduta.rental.central.application.history.RecordMigratedRide;
import com.moduta.rental.central.application.history.RecordRideEnd;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalResult;
import com.moduta.rental.central.domain.history.EndReason;
import com.moduta.rental.central.domain.history.EndedRide;
import com.moduta.rental.central.domain.history.MigratedRide;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

@CentralTest
class WithdrawalConcurrencyTest {

    private static final String RIDE = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";

    @Autowired
    LockWithdrawal lockWithdrawal;

    @Autowired
    ReleaseWithdrawal releaseWithdrawal;

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    RecordRideEnd recordRideEnd;

    @Autowired
    RecordMigratedRide recordMigratedRide;

    @Autowired
    CentralFixture fixture;

    @RepeatedTest(10)
    @DisplayName("F-RNT-27 같은 잠금 요청이 두 pod에 함께 와도 한 번 잠그고 같은 시각을 답한다")
    void locksOnce() {
        var outcomes = ConcurrentCalls.twice(() -> lock(REQUEST, REQUESTED_AT));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(outcomes.getFirst().value().lockedAt())
                .isAtSameInstantAs(outcomes.getLast().value().lockedAt());
        assertThat(fixture.count("withdrawal_lock")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-27 E2 잠금과 해제가 함께 와도 자리는 비고 그 요청은 해제로 남는다")
    void releasesWithLock() {
        var outcomes = ConcurrentCalls.together(() -> lock(REQUEST, REQUESTED_AT), () -> {
            releaseWithdrawal.execute(USER, REQUEST);
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
        assertThat(fixture.lock(REQUEST)).containsEntry("status", "RELEASED");
    }

    @RepeatedTest(10)
    @DisplayName("D-RNT-205 두 탈퇴 요청의 잠금이 함께 와도 나중에 접수한 요청의 잠금만 남는다")
    void keepsLaterLock() {
        var outcomes = ConcurrentCalls.together(
                () -> lock(REQUEST, REQUESTED_AT), () -> lock(LATER_REQUEST, REQUESTED_AT.plusDays(1)));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.slot(USER)).containsEntry("withdrawal_request_id", LATER_REQUEST);
        assertThat(fixture.lock(LATER_REQUEST)).containsEntry("status", "LOCKED");
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-34 E3 대여 종료가 탈퇴 확정과 함께 와도 회원 번호를 남기지 않고 연결을 끊은 시각을 남긴다")
    void unlinksEndedRide() {
        lock(REQUEST, REQUESTED_AT);

        var outcomes = ConcurrentCalls.together(this::confirm, () -> {
            recordRideEnd.execute(EndedRide.builder()
                    .rideId(RIDE)
                    .tenantId("001")
                    .userId(USER)
                    .bikeNo("001-000123")
                    .startedAt(REQUESTED_AT.minusHours(2))
                    .dueAt(REQUESTED_AT.minusHours(1))
                    .endedAt(REQUESTED_AT.minusHours(1))
                    .rentStationId("001-S1")
                    .returnStationId("001-S2")
                    .endReason(EndReason.RETURNED)
                    .build());
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.ride(RIDE)).containsEntry("user_id", null).doesNotContainEntry("unlinked_at", null);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-34 E3 이관 대여 저장이 탈퇴 확정과 함께 와도 회원 번호가 남은 내역이 없다")
    void unlinksMigratedRide() {
        lock(REQUEST, REQUESTED_AT);

        var outcomes = ConcurrentCalls.together(this::confirm, () -> {
            recordMigratedRide.execute(MigratedRide.builder()
                    .historyId(RIDE)
                    .tenantId("001")
                    .userId(USER)
                    .bikeNo("001-000123")
                    .startedAt(REQUESTED_AT.minusYears(1))
                    .endedAt(REQUESTED_AT.minusYears(1))
                    .rentStationId("001-S1")
                    .returnStationId("001-S2")
                    .endReason(EndReason.RETURNED)
                    .build());
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.count("ride_history WHERE user_id IS NOT NULL")).isZero();
    }

    private boolean confirm() {
        confirmWithdrawal.execute(USER, REQUEST, REQUESTED_AT.plusMinutes(1));
        return true;
    }

    private LockWithdrawalResult lock(String requestId, OffsetDateTime requestedAt) {
        return lockWithdrawal.execute(LockWithdrawalCommand.builder()
                .userId(USER)
                .withdrawalRequestId(requestId)
                .requestedAt(requestedAt)
                .build());
    }
}
