package com.moduta.rental.central.application.slot;

import static com.moduta.rental.central.CentralFixture.REQUESTED_AT;
import static com.moduta.rental.central.CentralFixture.USER;
import static com.moduta.rental.central.application.slot.SlotFixture.OTHER_REGION_RENT;
import static com.moduta.rental.central.application.slot.SlotFixture.RENT;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.CentralTest;
import com.moduta.rental.central.application.slot.dto.OccupySlotResult;
import com.moduta.rental.central.domain.fee.PendingFee;
import com.moduta.rental.central.domain.slot.SlotRejectCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

@CentralTest
@Import(SlotFixture.class)
class OccupySlotTest {

    private static final String FIRST_FEE = "002-0193d4e7-1da0-7fa4-a501-f4c7b1632011";
    private static final String SECOND_FEE = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632012";
    private static final String OTHER_USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632041";

    @Autowired
    SlotFixture slots;

    @Autowired
    CentralFixture fixture;

    @Test
    @DisplayName("F-RNT-33 쓰임 2: 빈 자리를 대여 요청으로 채우고, 같은 번호로 다시 오면 처음 결과를 돌려준다")
    void occupies() {
        OccupySlotResult first = slots.occupy(RENT);
        OccupySlotResult again = slots.occupy(RENT);

        assertThat(first.rejectCode()).isNull();
        assertThat(first.occupiedAt()).isNotNull();
        assertThat(again.rejectCode()).isNull();
        assertThat(again.occupiedAt()).isAtSameInstantAs(first.occupiedAt());
        assertThat(fixture.slot(USER))
                .containsEntry("slot_status", "OCCUPIED")
                .containsEntry("tenant_id", "001")
                .containsEntry("rent_request_id", RENT)
                .containsEntry("slot_seq", 0);
    }

    @Test
    @DisplayName("F-RNT-33 E1 다른 지역의 대여가 자리에 있으면 그 지자체와 번호를 알려 주며 거절한다")
    void rejectsWhileOccupied() {
        slots.occupy(OTHER_REGION_RENT);

        OccupySlotResult result = slots.occupy(RENT);

        assertThat(result.rejectCode()).isEqualTo(SlotRejectCode.SLOT_OCCUPIED);
        assertThat(result.occupant().tenantId()).isEqualTo("002");
        assertThat(result.occupant().rentRequestId()).isEqualTo(OTHER_REGION_RENT);
        assertThat(result.pendingFee()).isNull();
        assertThat(result.occupiedAt()).isNull();
        assertThat(fixture.slot(USER)).containsEntry("rent_request_id", OTHER_REGION_RENT);
    }

    @Test
    @DisplayName("F-RNT-33 E1 탈퇴 잠금이면 거절한다")
    void rejectsWhileWithdrawing() {
        slots.lockForWithdrawal();

        assertThat(slots.occupy(RENT)).isEqualTo(OccupySlotResult.rejected(SlotRejectCode.WITHDRAW_LOCKED));
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "WITHDRAW_LOCKED");
    }

    @Test
    @DisplayName("F-RNT-33 E1, D-RNT-220 반영 대기 요금이 있으면 거절하고, 여러 건이면 가장 먼저 막은 것을 알려 준다")
    void rejectsWhileFeePending() {
        fixture.addBlockingFee(USER, SECOND_FEE, REQUESTED_AT.plusHours(1));
        fixture.addBlockingFee(USER, FIRST_FEE, REQUESTED_AT);

        assertThat(slots.occupy(RENT)).isEqualTo(OccupySlotResult.blockedBy(new PendingFee("002", FIRST_FEE)));
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 2: 다른 회원의 반영 대기 요금은 막지 않는다")
    void ignoresFeeOfOthers() {
        fixture.addBlockingFee(OTHER_USER);

        assertThat(slots.occupy(RENT).rejectCode()).isNull();
    }

    @Test
    @DisplayName("F-RNT-33 E2 실패를 확정한 해제가 먼저 왔으면 늦게 온 자리 잡기를 거절하고 자리를 비워 둔다")
    void rejectsReleasedNumber() {
        slots.fail(RENT, 1);

        assertThat(slots.occupy(RENT)).isEqualTo(OccupySlotResult.rejected(SlotRejectCode.ALREADY_RELEASED));
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
    }

    @Test
    @DisplayName("D-RNT-220 이미 해제한 번호면 자리에 다른 대여가 있고 요금이 막고 있어도 '이미 해제한 번호'로 답한다")
    void answersReleasedFirst() {
        slots.fail(RENT, 1);
        slots.occupy(OTHER_REGION_RENT);
        fixture.addBlockingFee(USER);

        assertThat(slots.occupy(RENT).rejectCode()).isEqualTo(SlotRejectCode.ALREADY_RELEASED);
    }

    @Test
    @DisplayName("D-RNT-220 자리에 다른 대여가 있으면 요금이 막고 있어도 '자리 있음'으로 답한다")
    void answersOccupiedBeforeFee() {
        slots.occupy(OTHER_REGION_RENT);
        fixture.addBlockingFee(USER);

        OccupySlotResult result = slots.occupy(RENT);

        assertThat(result.rejectCode()).isEqualTo(SlotRejectCode.SLOT_OCCUPIED);
        assertThat(result.pendingFee()).isNull();
    }

    @Test
    @DisplayName("D-RNT-220 탈퇴 잠금 뒤에 요금이 막았으면 '탈퇴 잠금'으로 답한다")
    void answersWithdrawalBeforeFee() {
        slots.lockForWithdrawal();
        fixture.addBlockingFee(USER);

        assertThat(slots.occupy(RENT)).isEqualTo(OccupySlotResult.rejected(SlotRejectCode.WITHDRAW_LOCKED));
    }
}
