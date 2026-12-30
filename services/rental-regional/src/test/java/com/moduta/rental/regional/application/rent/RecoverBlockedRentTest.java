package com.moduta.rental.regional.application.rent;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.port.CentralSlotPort.BlockReason;
import com.moduta.rental.regional.application.rent.dto.RecoverBlockedRentCommand;
import com.moduta.rental.regional.domain.rent.SlotHolder;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

@RentTest
class RecoverBlockedRentTest {

    @Autowired
    RecoverBlockedRent recoverBlockedRent;

    @Autowired
    RentScenario scenario;

    @Autowired
    CentralSlotPort slots;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void prepare() {
        device = scenario.prepare();
    }

    @Test
    @DisplayName("F-RNT-01 E1, D-RNT-132 실패한 지 1분이 지난 요청의 자리 해제를 새 차수로, 1분에 한 번만 다시 보낸다")
    void resendsFailedRelease() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        clearEvents();

        clock.advance(Duration.ofSeconds(59));
        recover(BlockReason.SLOT, id);
        assertThat(events("EV-RNT-11")).isEmpty();

        clock.advance(Duration.ofSeconds(1));
        recover(BlockReason.SLOT, id);
        recover(BlockReason.SLOT, id);
        assertThat(events("EV-RNT-11")).hasSize(1);
        assertThat(events("EV-RNT-11").getFirst().get("slotSeq").asInt()).isEqualTo(2);

        clock.advance(Duration.ofMinutes(1));
        recover(BlockReason.SLOT, id);
        assertThat(events("EV-RNT-11")).hasSize(2);
    }

    @Test
    @DisplayName("F-RNT-01 E1 신고로 자리를 비운 요청은 바로 다시 보내고, 진행 중인 요청은 풀지 않는다")
    void resendsReportRelease() {
        String id = scenario.approve(device, USER);
        clearEvents();
        recover(BlockReason.SLOT, id);
        assertThat(events("EV-RNT-11")).isEmpty();

        scenario.releaseByReport(id);
        recover(BlockReason.SLOT, id);
        assertThat(events("EV-RNT-11").getFirst().get("releaseReason").asString())
                .isEqualTo("REPORT_RELEASED");
    }

    @Test
    @DisplayName("F-RNT-01 E1 끝난 대여면 대여 종료의 자리 해제를, 요금에 막혔으면 마지막 요금 확정을 다시 보낸다")
    void resendsRentalEnd() {
        addEndedRental();
        clearEvents();
        recover(BlockReason.SLOT, "001-R1");
        recover(BlockReason.FEE_PENDING, "001-R1");
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();

        clock.advance(Duration.ofMinutes(1));
        recover(BlockReason.SLOT, "001-R1");
        recover(BlockReason.SLOT, "001-R1");
        recover(BlockReason.FEE_PENDING, "001-R1");
        recover(BlockReason.FEE_PENDING, "001-R1");

        assertThat(events("EV-RNT-11")).hasSize(1);
        assertThat(events("EV-RNT-11").getFirst().get("releaseReason").asString())
                .isEqualTo("RENTAL_ENDED");
        assertThat(events("EV-RNT-02")).hasSize(1);
        assertThat(events("EV-RNT-02").getFirst().get("rentalId").asString()).isEqualTo("001-R1");
        assertThat(events("EV-RNT-02").getFirst().get("feeRevision").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("F-RNT-01 E1 billing이 거절한 요금은 다시 보내지 않는다")
    void skipsRejectedFee() {
        addEndedRental();
        fixture.jdbc()
                .sql("UPDATE rental_fee SET billing_result = 'REJECTED', result_at = confirmed_at, reject_reason = 'X'")
                .update();
        clearEvents();
        clock.advance(Duration.ofMinutes(5));

        recover(BlockReason.FEE_PENDING, "001-R1");

        assertThat(events("EV-RNT-02")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-01 E1, D-RNT-134 다른 지역의 건이면 이벤트를 보내지 않고 중앙 rental에 맡긴다")
    void asksCentral() {
        SlotHolder other = new SlotHolder("002", "002-R1");
        clearEvents();

        recoverBlockedRent.execute(new RecoverBlockedRentCommand(USER, BlockReason.FEE_PENDING, other));

        verify(slots).requestRecovery(USER, BlockReason.FEE_PENDING, other);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    /** 방금 끝나고 요금을 확정한 대여 */
    private void addEndedRental() {
        fixture.addRental("001-R1", BIKE, USER, "ENDED");
        clock.advance(Duration.ofMinutes(10));
        fixture.jdbc().sql("""
                        WITH fee AS (
                            INSERT INTO rental_fee (rental_id, revision, amount, end_reason, ended_at, confirmed_at)
                            SELECT rental_id, 1, 1000, end_reason, ended_at, ended_at FROM rental
                        )
                        INSERT INTO rental_end_record
                            (rental_id, started_on, first_recorded_on, first_ended_at, first_end_reason,
                             is_first_late_return, is_first_no_charge)
                        SELECT rental_id, ended_at::date, ended_at::date, ended_at, end_reason, false, false
                        FROM rental
                        """).update();
        fixture.jdbc().sql("UPDATE rental SET fee_revision = 1").update();
    }

    private void recover(BlockReason reason, String number) {
        recoverBlockedRent.execute(new RecoverBlockedRentCommand(USER, reason, new SlotHolder("001", number)));
    }

    private void clearEvents() {
        fixture.jdbc().sql("DELETE FROM outbox_event").update();
    }

    private List<JsonNode> events(String type) {
        return OutboxEvents.ofType(fixture.jdbc(), type).stream()
                .map(OutboxEvents.Saved::payload)
                .toList();
    }
}
