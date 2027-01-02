package com.moduta.rental.central.application.slot;

import static com.moduta.rental.central.CentralFixture.USER;
import static com.moduta.rental.central.application.slot.SlotFixture.OTHER_REGION_RENT;
import static com.moduta.rental.central.application.slot.SlotFixture.RENT;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.CentralTest;
import com.moduta.rental.central.application.fee.RecordFeeApplied;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

@CentralTest
@Import(SlotFixture.class)
class ReleaseSlotTest {

    @Autowired
    SlotFixture slots;

    @Autowired
    RecordFeeApplied recordFeeApplied;

    @Autowired
    CentralFixture fixture;

    @Test
    @DisplayName("F-RNT-33 쓰임 4: 대여가 끝나면 자리를 비우면서 0원보다 큰 첫 요금으로 새 대여를 막는다")
    void releasesAndBlocks() {
        slots.occupy(RENT);

        slots.end(RENT, 0, 1000);

        assertThat(fixture.slot(USER))
                .containsEntry("slot_status", "EMPTY")
                .containsEntry("tenant_id", null)
                .containsEntry("rent_request_id", null)
                .containsEntry("occupied_at", null);
        assertThat(fixture.release(RENT, 0))
                .containsEntry("user_id", USER)
                .containsEntry("tenant_id", "001")
                .containsEntry("release_reason", "RENTAL_ENDED")
                .containsEntry("fee_revision", 1)
                .containsEntry("fee_amount", 1000)
                .containsEntry("was_occupied", true);
        assertThat(fixture.feeState(RENT))
                .containsEntry("tenant_id", "001")
                .containsEntry("user_id", USER)
                .containsEntry("first_amount", 1000)
                .containsEntry("is_blocking", true)
                .containsEntry("applied_revision", null)
                .doesNotContainEntry("registered_at", null);
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 4: 0원이면 요금만 적고 새 대여를 막지 않는다")
    void doesNotBlockOnZeroFee() {
        slots.occupy(RENT);

        slots.end(RENT, 0, 0);

        assertThat(fixture.feeState(RENT))
                .containsEntry("first_amount", 0)
                .containsEntry("is_blocking", false)
                .containsEntry("registered_at", null);
        assertThat(slots.occupy(OTHER_REGION_RENT).rejectCode()).isNull();
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 4: 요금이 아직 확정되지 않았거나 대여가 실패했으면 자리만 비운다")
    void releasesWithoutFee() {
        slots.occupy(RENT);
        slots.end(RENT, 0, null);
        slots.occupy(OTHER_REGION_RENT);
        slots.fail(OTHER_REGION_RENT, 1);

        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY");
        assertThat(fixture.release(RENT, 0)).containsEntry("fee_amount", null);
        assertThat(fixture.release(OTHER_REGION_RENT, 1)).containsEntry("release_reason", "REQUEST_FAILED");
        assertThat(fixture.count("rental_fee_state")).isZero();
    }

    @Test
    @DisplayName("D-RNT-132 같은 해제가 다시 와도 새로 잡은 자리와 이미 푼 요금을 바꾸지 않는다")
    void ignoresRepeatedRelease() {
        slots.occupy(RENT);
        slots.end(RENT, 0, 1000);
        recordFeeApplied.execute(RENT, "001", 1);
        slots.occupy(OTHER_REGION_RENT);

        slots.end(RENT, 0, 1000);

        assertThat(fixture.slot(USER)).containsEntry("rent_request_id", OTHER_REGION_RENT);
        assertThat(fixture.feeState(RENT)).containsEntry("is_blocking", false);
        assertThat(fixture.count("slot_release")).isOne();
    }

    @Test
    @DisplayName("F-RNT-33 E4 그 번호가 자리에 없으면 자리는 두고 해제한 번호와 요금만 남긴다")
    void recordsReleaseOfAbsentNumber() {
        slots.occupy(OTHER_REGION_RENT);

        slots.end(RENT, 0, 1000);

        assertThat(fixture.slot(USER)).containsEntry("rent_request_id", OTHER_REGION_RENT);
        assertThat(fixture.release(RENT, 0)).containsEntry("was_occupied", false);
        assertThat(fixture.feeState(RENT)).containsEntry("is_blocking", true);
    }

    @Test
    @DisplayName("F-RNT-33 E5 요금 반영 완료가 먼저 왔으면 새 대여를 막지 않는다")
    void doesNotBlockAppliedFee() {
        slots.occupy(RENT);
        recordFeeApplied.execute(RENT, "001", 1);

        slots.end(RENT, 0, 1000);

        assertThat(fixture.feeState(RENT))
                .containsEntry("user_id", USER)
                .containsEntry("first_amount", 1000)
                .containsEntry("applied_revision", 1)
                .containsEntry("is_blocking", false)
                .containsEntry("registered_at", null);
        assertThat(slots.occupy(OTHER_REGION_RENT).rejectCode()).isNull();
    }

    @Test
    @DisplayName("F-RNT-33 E9 뒤 차수로 다시 잡은 자리는 앞 차수의 늦은 해제가 비우지 않고 기록만 남는다")
    void keepsLaterReoccupation() {
        slots.occupy(RENT);
        slots.reoccupy(RENT, 2);

        slots.fail(RENT, 1);

        assertThat(fixture.slot(USER)).containsEntry("rent_request_id", RENT).containsEntry("slot_seq", 2);
        assertThat(fixture.release(RENT, 1)).containsEntry("release_reason", "REQUEST_FAILED");

        slots.end(RENT, 2, 1000);

        assertThat(fixture.slot(USER)).containsEntry("slot_status", "EMPTY").containsEntry("slot_seq", 0);
        assertThat(fixture.feeState(RENT)).containsEntry("is_blocking", true);
    }

    @Test
    @DisplayName("D-RNT-206 탈퇴가 확정된 회원의 늦은 해제는 기록도 요금도 남기지 않고 탈퇴 잠금을 지킨다")
    void ignoresWithdrawnUser() {
        slots.withdraw();

        slots.end(RENT, 0, 1000);

        assertThat(fixture.count("slot_release")).isZero();
        assertThat(fixture.count("rental_fee_state")).isZero();
        assertThat(fixture.slot(USER)).containsEntry("slot_status", "WITHDRAW_LOCKED");
    }
}
