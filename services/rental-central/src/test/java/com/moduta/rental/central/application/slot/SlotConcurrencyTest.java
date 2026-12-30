package com.moduta.rental.central.application.slot;

import static com.moduta.rental.central.CentralFixture.REQUEST;
import static com.moduta.rental.central.CentralFixture.REQUESTED_AT;
import static com.moduta.rental.central.CentralFixture.USER;
import static com.moduta.rental.central.application.slot.SlotFixture.OTHER_REGION_RENT;
import static com.moduta.rental.central.application.slot.SlotFixture.RENT;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.CentralTest;
import com.moduta.rental.central.application.fee.RecordFeeApplied;
import com.moduta.rental.central.application.fee.RegisterFirstFee;
import com.moduta.rental.central.application.slot.dto.OccupySlotResult;
import com.moduta.rental.central.application.withdrawal.ConfirmWithdrawal;
import com.moduta.rental.central.domain.fee.FirstFee;
import com.moduta.rental.central.domain.slot.SlotAvailability;
import com.moduta.rental.central.domain.slot.SlotRejectCode;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

@CentralTest
@Import(SlotFixture.class)
class SlotConcurrencyTest {

    @Autowired
    SlotFixture slots;

    @Autowired
    GetSlot getSlot;

    @Autowired
    RegisterFirstFee registerFirstFee;

    @Autowired
    RecordFeeApplied recordFeeApplied;

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    CentralFixture fixture;

    @RepeatedTest(20)
    @DisplayName("F-RNT-33 E10 두 지역이 함께 자리를 잡아도 하나만 잡고 다른 하나에는 잡은 대여를 알려 준다")
    void occupiesOnce() {
        List<OccupySlotResult> results = succeed(() -> slots.occupy(RENT), () -> slots.occupy(OTHER_REGION_RENT));

        assertThat(results)
                .extracting(OccupySlotResult::rejectCode)
                .containsExactlyInAnyOrder(null, SlotRejectCode.SLOT_OCCUPIED);
        Object winner = fixture.slot(USER).get("rent_request_id");
        assertThat(results)
                .filteredOn(result -> result.occupant() != null)
                .singleElement()
                .satisfies(
                        result -> assertThat(result.occupant().rentRequestId()).isEqualTo(winner));
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-33 E10 한 지역의 자리 잡기와 다른 지역의 다시 잡기가 함께 와도 하나만 잡는다")
    void occupiesOrReoccupies() {
        slots.fail(RENT, 1);

        List<Object> results = succeed(
                () -> slots.occupy(OTHER_REGION_RENT).rejectCode() == null,
                () -> slots.reoccupy(RENT, 2).rejectCode() == null);

        assertThat(results).containsExactlyInAnyOrder(true, false);
        assertThat(fixture.slot(USER))
                .containsEntry("rent_request_id", results.getFirst().equals(true) ? OTHER_REGION_RENT : RENT);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-33 E10 실패 확정의 해제가 자리 잡기와 함께 와도 자리는 빈다")
    void releasesWithOccupation() {
        succeed(() -> slots.occupy(RENT), run(() -> slots.fail(RENT, 1)));

        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-33 E8·E10 뒤 차수의 해제가 다시 잡기와 함께 와도 자리는 빈다")
    void releasesWithReoccupation() {
        succeed(() -> slots.reoccupy(RENT, 1), run(() -> slots.fail(RENT, 2)));

        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-33 E9·E10 앞 차수의 해제가 다시 잡기와 함께 와도 다시 잡은 자리가 남는다")
    void keepsReoccupation() {
        slots.occupy(RENT);

        succeed(() -> slots.reoccupy(RENT, 2), run(() -> slots.fail(RENT, 1)));

        assertThat(fixture.slot(USER)).containsEntry("rent_request_id", RENT).containsEntry("slot_seq", 2);
    }

    @RepeatedTest(20)
    @DisplayName("D-RNT-125 대여 종료와 함께 다음 대여나 조회가 와도 자리도 요금도 없는 순간이 보이지 않는다")
    void neverShowsFreeSlotBeforeFee() {
        slots.occupy(RENT);

        List<Object> results = succeed(
                () -> {
                    slots.end(RENT, 0, 1000);
                    return getSlot.execute(USER);
                },
                () -> getSlot.execute(USER));

        assertThat(results).allSatisfy(result -> {
            SlotAvailability availability = (SlotAvailability) result;
            assertThat(availability.occupant() != null || availability.pendingFee() != null)
                    .isTrue();
        });
    }

    @RepeatedTest(20)
    @DisplayName("D-RNT-125 대여 종료와 다음 자리 잡기가 함께 와도 요금이 반영되기 전에는 새로 잡지 못한다")
    void blocksNextOccupation() {
        slots.occupy(RENT);

        succeed(run(() -> slots.end(RENT, 0, 1000)), () -> {
            OccupySlotResult result = slots.occupy(OTHER_REGION_RENT);
            assertThat(result.rejectCode()).isIn(SlotRejectCode.SLOT_OCCUPIED, SlotRejectCode.FEE_PENDING);
            return result;
        });

        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-33 E5·E10 요금 등록과 반영 완료가 함께 와도 새 대여를 막지 않는다")
    void appliesWithRegistration() {
        slots.occupy(RENT);

        succeed(run(() -> slots.end(RENT, 0, 1000)), run(() -> recordFeeApplied.execute(RENT, "001", 1)));

        assertThat(fixture.feeState(RENT))
                .containsEntry("first_amount", 1000)
                .containsEntry("applied_revision", 1)
                .containsEntry("is_blocking", false);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-27·33 자리 잡기와 탈퇴 잠금이 함께 와도 하나만 된다")
    void occupiesOrLocks() {
        List<Object> results = succeed(
                () -> slots.occupy(RENT).rejectCode() == null,
                () -> slots.lockForWithdrawal().rejectCode() == null);

        assertThat(results).containsExactlyInAnyOrder(true, false);
    }

    @RepeatedTest(20)
    @DisplayName("D-RNT-206 늦은 해제와 요금이 탈퇴 확정과 함께 와도 회원 번호가 남은 기록이 없다")
    void leavesNoLinkAfterWithdrawal() {
        slots.lockForWithdrawal();

        succeed(run(() -> confirmWithdrawal.execute(USER, REQUEST, REQUESTED_AT.plusHours(1))), run(() -> {
            slots.end(RENT, 0, 1000);
            registerFirstFee.execute(new FirstFee(OTHER_REGION_RENT, "002", USER, 1000));
        }));

        assertThat(fixture.count("slot_release")).isZero();
        assertThat(fixture.count("rental_fee_state WHERE user_id IS NOT NULL OR is_blocking"))
                .isZero();
    }

    /** 두 호출이 모두 예외 없이 끝나야 한다. */
    private static <T> List<T> succeed(Callable<? extends T> first, Callable<? extends T> second) {
        List<Outcome<T>> outcomes = ConcurrentCalls.together(first::call, second::call);
        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        return outcomes.stream().map(Outcome::value).filter(Objects::nonNull).toList();
    }

    private static Callable<Object> run(Runnable action) {
        return () -> {
            action.run();
            return true;
        };
    }
}
