package com.moduta.rental.central.application.slot;

import static com.moduta.rental.central.CentralFixture.REQUESTED_AT;
import static com.moduta.rental.central.CentralFixture.USER;
import static com.moduta.rental.central.application.slot.SlotFixture.OTHER_REGION_RENT;
import static com.moduta.rental.central.application.slot.SlotFixture.RENT;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.CentralTest;
import com.moduta.rental.central.domain.fee.PendingFee;
import com.moduta.rental.central.domain.slot.SlotAvailability;
import com.moduta.rental.central.domain.slot.SlotStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

@CentralTest
@Import(SlotFixture.class)
class GetSlotTest {

    @Autowired
    GetSlot getSlot;

    @Autowired
    GetCurrentSlot getCurrentSlot;

    @Autowired
    SlotFixture slots;

    @Autowired
    CentralFixture fixture;

    @Test
    @DisplayName("F-RNT-33 쓰임 1·7: 한 번도 대여하지 않은 회원은 비어 있음으로 답하고 행을 만들지 않는다")
    void readsEmptySlot() {
        assertThat(getSlot.execute(USER)).isEqualTo(new SlotAvailability(SlotStatus.EMPTY, null, null));
        assertThat(getCurrentSlot.execute(USER)).isEmpty();

        assertThat(fixture.count("user_slot")).isZero();
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 1·7: 자리에 있는 대여의 지자체, 번호, 들어온 시각을 준다")
    void readsOccupant() {
        slots.occupy(OTHER_REGION_RENT);

        SlotAvailability availability = getSlot.execute(USER);

        assertThat(availability.slotStatus()).isEqualTo(SlotStatus.OCCUPIED);
        assertThat(availability.occupant().tenantId()).isEqualTo("002");
        assertThat(availability.occupant().rentRequestId()).isEqualTo(OTHER_REGION_RENT);
        assertThat(availability.pendingFee()).isNull();
        assertThat(getCurrentSlot.execute(USER)).contains(availability.occupant());
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 1, D-RNT-220 반영 대기 요금이 여러 건이면 가장 먼저 막은 것을 준다")
    void readsOldestFee() {
        fixture.addBlockingFee(USER, RENT, REQUESTED_AT.plusHours(1));
        fixture.addBlockingFee(USER, OTHER_REGION_RENT, REQUESTED_AT);

        assertThat(getSlot.execute(USER))
                .isEqualTo(new SlotAvailability(SlotStatus.EMPTY, null, new PendingFee("002", OTHER_REGION_RENT)));
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 1·7: 탈퇴 잠금이면 탈퇴 잠금으로 답하고 진행 중 대여는 없다")
    void readsWithdrawalLock() {
        slots.lockForWithdrawal();

        assertThat(getSlot.execute(USER)).isEqualTo(new SlotAvailability(SlotStatus.WITHDRAW_LOCKED, null, null));
        assertThat(getCurrentSlot.execute(USER)).isEmpty();
    }
}
