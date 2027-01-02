package com.moduta.rental.regional.application.rent;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.fee.FeeRows;
import com.moduta.rental.regional.application.fee.ResendUnsettledFees;
import com.moduta.rental.regional.application.port.CentralSlotPort.BlockReason;
import com.moduta.rental.regional.application.rent.dto.RecoverBlockedRentCommand;
import com.moduta.rental.regional.application.rent.dto.ResendLostEventCommand;
import com.moduta.rental.regional.application.rent.dto.ResendStatus;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rent.SlotHolder;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

@RentTest
class ResendLostEventTest {

    private static final String RENTAL = "001-R1";

    @Autowired
    ResendLostEvent resendLostEvent;

    @Autowired
    RecoverBlockedRent recoverBlockedRent;

    @Autowired
    ResendUnsettledFees resendUnsettledFees;

    @Autowired
    RentScenario scenario;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;
    FeeRows fees;

    @BeforeEach
    void prepare() {
        device = scenario.prepare();
        fees = new FeeRows(fixture);
    }

    @Test
    @DisplayName("API-RNT-46, D-RNT-132 진행 중인 대여 요청의 자리는 보내지 않고, 신고로 비웠으면 바로 새 차수로 다시 보낸다")
    void resendsReportRelease() {
        String id = scenario.approve(device, USER);
        assertThat(resend(BlockReason.SLOT, id)).isEqualTo(ResendStatus.NOT_ELIGIBLE);

        scenario.releaseByReport(id);
        clearEvents();
        assertThat(resend(BlockReason.SLOT, id)).isEqualTo(ResendStatus.RESENT);
        assertThat(resend(BlockReason.SLOT, id)).isEqualTo(ResendStatus.THROTTLED);

        assertThat(events("EV-RNT-11")).isOne();
    }

    @Test
    @DisplayName("API-RNT-46, D-RNT-132 실패한 대여 요청의 자리는 1분이 지나야, 1분에 한 번만 다시 보낸다")
    void resendsFailedRelease() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        clearEvents();
        clock.advance(Duration.ofSeconds(59));
        assertThat(resend(BlockReason.SLOT, id)).isEqualTo(ResendStatus.NOT_ELIGIBLE);

        clock.advance(Duration.ofSeconds(1));
        assertThat(resend(BlockReason.SLOT, id)).isEqualTo(ResendStatus.RESENT);
        clock.advance(Duration.ofSeconds(59));
        assertThat(resend(BlockReason.SLOT, id)).isEqualTo(ResendStatus.THROTTLED);
        clock.advance(Duration.ofSeconds(1));
        assertThat(resend(BlockReason.SLOT, id)).isEqualTo(ResendStatus.RESENT);

        assertThat(events("EV-RNT-11")).isEqualTo(2);
    }

    @Test
    @DisplayName("API-RNT-46, D-RNT-134 요금은 확정 1분 뒤 최종 거절을 뺀 가장 큰 차수로 다시 보내고, 보낼 차수가 없으면 보내지 않는다")
    void resendsFee() {
        fees.addRental(RENTAL, 1000);
        fees.addRevision(RENTAL, 2, 500, START);
        setResult(2, "REJECTED");
        assertThat(resend(BlockReason.FEE_PENDING, RENTAL)).isEqualTo(ResendStatus.NOT_ELIGIBLE);

        clock.advance(Duration.ofMinutes(1));
        assertThat(resend(BlockReason.FEE_PENDING, RENTAL)).isEqualTo(ResendStatus.RESENT);
        assertThat(resend(BlockReason.FEE_PENDING, RENTAL)).isEqualTo(ResendStatus.THROTTLED);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-02"))
                .singleElement()
                .satisfies(event ->
                        assertThat(event.payload().get("feeRevision").asInt()).isEqualTo(1));

        setResult(1, "REJECTED");
        clock.advance(Duration.ofMinutes(1));
        assertThat(resend(BlockReason.FEE_PENDING, RENTAL)).isEqualTo(ResendStatus.NOT_ELIGIBLE);
    }

    @Test
    @DisplayName("API-RNT-46 billing이 이미 반영한 요금도 다시 보낸다. 중앙 rental이 반영 완료를 놓쳤을 수 있다")
    void resendsAppliedFee() {
        fees.addRental(RENTAL, 1000);
        setResult(1, "APPLIED");
        clock.advance(Duration.ofMinutes(1));

        assertThat(resend(BlockReason.FEE_PENDING, RENTAL)).isEqualTo(ResendStatus.RESENT);
    }

    @Test
    @DisplayName("API-RNT-46 아직 끝나지 않은 대여와 요금 미확정인 대여는 자리와 요금을 보내지 않는다")
    void skipsUnfinished() {
        fixture.addRental(RENTAL, "001-000002", USER, "RIDING");
        clock.advance(Duration.ofHours(1));

        assertThat(resend(BlockReason.SLOT, RENTAL)).isEqualTo(ResendStatus.NOT_ELIGIBLE);
        assertThat(resend(BlockReason.FEE_PENDING, RENTAL)).isEqualTo(ResendStatus.NOT_ELIGIBLE);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(BlockReason.class)
    @DisplayName("API-RNT-46 이 지역에 없는 번호, 다른 이용자의 번호, 탈퇴로 회원 번호를 지운 대여는 404다")
    void rejectsUnknown(BlockReason reason) {
        fees.addRental(RENTAL, OTHER_USER, 1000, START);
        fees.addRental("001-R2", null, 1000, START);
        clock.advance(Duration.ofHours(1));

        for (String id : new String[] {"001-R9", RENTAL, "001-R2"}) {
            assertThatThrownBy(() -> resend(reason, id))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND));
        }
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    @Test
    @DisplayName("API-RNT-46 앞 3자리가 이 지역이 아닌 번호는 400이다")
    void rejectsOtherRegion() {
        assertThatThrownBy(() -> resend(BlockReason.SLOT, "002-R1"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_INVALID_REQUEST));
    }

    @Test
    @DisplayName("D-RNT-132·134 이 지역에서 직접 온 재시도와 중앙을 거친 요청을 합쳐 대여당 1분에 한 번만 보낸다")
    void sharesLimitWithDirectRetry() {
        fees.addRental(RENTAL, 1000);
        clock.advance(Duration.ofMinutes(1));

        recoverBlockedRent.execute(
                new RecoverBlockedRentCommand(USER, BlockReason.FEE_PENDING, new SlotHolder("001", RENTAL)));

        assertThat(resend(BlockReason.FEE_PENDING, RENTAL)).isEqualTo(ResendStatus.THROTTLED);
        assertThat(events("EV-RNT-02")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("D-RNT-134 직접 온 재시도와 중앙을 거친 요청이 겹쳐도 한 번만 보낸다")
    void sendsOnceTogether() {
        fees.addRental(RENTAL, 1000);
        clock.advance(Duration.ofMinutes(1));

        var outcomes = ConcurrentCalls.twice(() -> resend(BlockReason.FEE_PENDING, RENTAL));

        assertThat(outcomes)
                .extracting(outcome -> outcome.value())
                .containsExactlyInAnyOrder(ResendStatus.RESENT, ResendStatus.THROTTLED);
        assertThat(events("EV-RNT-02")).isOne();
    }

    @Test
    @DisplayName("D-RNT-232 재시도는 스케줄의 다음 시각과 횟수를, 스케줄은 재시도의 1분 제한을 바꾸지 않는다")
    void keepsScheduleApart() {
        fees.addRental(RENTAL, 1000);
        Map<String, Object> before = fixture.row("SELECT next_send_at, send_count FROM rental_fee");
        clock.advance(Duration.ofMinutes(10));

        assertThat(resend(BlockReason.FEE_PENDING, RENTAL)).isEqualTo(ResendStatus.RESENT);
        assertThat(fixture.row("SELECT next_send_at, send_count FROM rental_fee"))
                .isEqualTo(before);

        Map<String, Object> resentAt = fixture.row("SELECT fee_resent_at FROM rental");
        resendUnsettledFees.execute();
        assertThat(events("EV-RNT-02")).isEqualTo(2);
        assertThat(fixture.row("SELECT fee_resent_at FROM rental")).isEqualTo(resentAt);
    }

    private ResendStatus resend(BlockReason reason, String rentRequestId) {
        return resendLostEvent.execute(ResendLostEventCommand.builder()
                .userId(USER)
                .reason(reason)
                .rentRequestId(rentRequestId)
                .build());
    }

    private void setResult(int revision, String result) {
        fixture.jdbc()
                .sql("""
                        UPDATE rental_fee SET billing_result = :result, result_at = confirmed_at, next_send_at = NULL,
                               reject_reason = CASE WHEN :result = 'REJECTED' THEN 'X' END
                        WHERE revision = :revision
                        """)
                .param("revision", revision)
                .param("result", result)
                .update();
    }

    private void clearEvents() {
        fixture.jdbc().sql("DELETE FROM outbox_event").update();
    }

    private int events(String type) {
        return OutboxEvents.ofType(fixture.jdbc(), type).size();
    }
}
