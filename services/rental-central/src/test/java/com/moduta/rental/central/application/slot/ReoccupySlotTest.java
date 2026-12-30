package com.moduta.rental.central.application.slot;

import static com.moduta.rental.central.CentralFixture.USER;
import static com.moduta.rental.central.application.slot.SlotFixture.OTHER_REGION_RENT;
import static com.moduta.rental.central.application.slot.SlotFixture.RENT;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.CentralTest;
import com.moduta.rental.central.application.slot.dto.ReoccupySlotResult;
import com.moduta.rental.central.domain.slot.SlotRejectCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

@CentralTest
@Import(SlotFixture.class)
class ReoccupySlotTest {

    @Autowired
    SlotFixture slots;

    @Autowired
    CentralFixture fixture;

    @Test
    @DisplayName("F-RNT-33 쓰임 3: 실패로 비운 번호를 뒤 차수로 다시 채우고, 반영 대기 요금은 보지 않는다")
    void reoccupiesReleasedNumber() {
        slots.occupy(RENT);
        slots.fail(RENT, 1);
        fixture.addBlockingFee(USER);

        assertThat(slots.reoccupy(RENT, 2)).isEqualTo(ReoccupySlotResult.taken());

        assertThat(fixture.slot(USER))
                .containsEntry("slot_status", "OCCUPIED")
                .containsEntry("tenant_id", "001")
                .containsEntry("rent_request_id", RENT)
                .containsEntry("slot_seq", 2)
                .doesNotContainEntry("occupied_at", null);
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 3: 이미 그 번호의 자리면 들어온 시각은 두고 더 큰 차수로만 바꾼다")
    void raisesSlotSeqOnly() {
        slots.occupy(RENT);
        Object occupiedAt = fixture.slot(USER).get("occupied_at");

        assertThat(slots.reoccupy(RENT, 3)).isEqualTo(ReoccupySlotResult.taken());
        assertThat(slots.reoccupy(RENT, 2)).isEqualTo(ReoccupySlotResult.taken());

        assertThat(fixture.slot(USER)).containsEntry("slot_seq", 3).containsEntry("occupied_at", occupiedAt);
    }

    @Test
    @DisplayName("F-RNT-33 E3 자리에 다른 대여가 있으면 그 지자체와 번호를 알려 주며 거절한다")
    void rejectsWhileOccupied() {
        slots.fail(RENT, 1);
        slots.occupy(OTHER_REGION_RENT);

        ReoccupySlotResult result = slots.reoccupy(RENT, 2);

        assertThat(result.rejectCode()).isEqualTo(SlotRejectCode.SLOT_OCCUPIED);
        assertThat(result.occupant().rentRequestId()).isEqualTo(OTHER_REGION_RENT);
        assertThat(fixture.slot(USER))
                .containsEntry("rent_request_id", OTHER_REGION_RENT)
                .containsEntry("slot_seq", 0);
    }

    @Test
    @DisplayName("F-RNT-33 E3 탈퇴 잠금이면 거절한다")
    void rejectsWhileWithdrawing() {
        slots.lockForWithdrawal();

        assertThat(slots.reoccupy(RENT, 1)).isEqualTo(ReoccupySlotResult.rejected(SlotRejectCode.WITHDRAW_LOCKED));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    @DisplayName("F-RNT-33 E8 그 차수나 뒤 차수의 해제를 이미 받았으면 자리가 비어 있어도 거절한다")
    void rejectsLateCall(int slotSeq) {
        slots.fail(RENT, 2);

        assertThat(slots.reoccupy(RENT, slotSeq))
                .isEqualTo(ReoccupySlotResult.rejected(SlotRejectCode.ALREADY_RELEASED));
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
    }

    @Test
    @DisplayName("D-RNT-220 해제를 이미 받은 차수면 자리에 다른 대여가 있어도 '이미 해제한 번호'로 답한다")
    void answersReleasedFirst() {
        slots.fail(RENT, 1);
        slots.occupy(OTHER_REGION_RENT);

        assertThat(slots.reoccupy(RENT, 1)).isEqualTo(ReoccupySlotResult.rejected(SlotRejectCode.ALREADY_RELEASED));
    }
}
