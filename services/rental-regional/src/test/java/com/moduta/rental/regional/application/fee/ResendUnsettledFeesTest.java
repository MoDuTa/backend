package com.moduta.rental.regional.application.fee;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.fee.FeeRows.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.fee.dto.ApplyChargeResultCommand;
import com.moduta.rental.regional.application.port.FeeEventPort;
import com.moduta.rental.regional.domain.rental.ChargeResult;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@CopyTest
class ResendUnsettledFeesTest {

    private static final String RENTAL = "001-R1";

    @Autowired
    ResendUnsettledFees resendUnsettledFees;

    @Autowired
    ApplyChargeResult applyChargeResult;

    @MockitoSpyBean
    FeeEventPort events;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    FeeRows fees;

    @BeforeEach
    void prepare() {
        fees = new FeeRows(fixture);
    }

    @Test
    @DisplayName("F-RNT-22 E3 결과가 없으면 0원도 10분 뒤, 다시 1시간 뒤, 그 뒤 하루 한 번 같은 차수로 다시 보낸다")
    void resendsByLadder() {
        fees.addRental(RENTAL, 0);
        Duration first = Duration.ofMinutes(10);
        Duration second = first.plusHours(1);

        moveAndRun(first.minusSeconds(1), 0);
        moveAndRun(first, 1);
        moveAndRun(second.minusSeconds(1), 1);
        moveAndRun(second, 2);
        moveAndRun(second.plusDays(1).minusSeconds(1), 2);
        moveAndRun(second.plusDays(1), 3);
        moveAndRun(second.plusDays(2), 4);

        assertThat(sent())
                .extracting(OutboxEvents.Saved::payload)
                .containsOnly(sent().getFirst().payload());
        assertThat(sent().getFirst().payload().get("feeRevision").asInt()).isEqualTo(1);
        assertThat(sent().getFirst().payload().get("userId").asString()).isEqualTo(USER);
    }

    @Test
    @DisplayName("F-RNT-22 E3, D-RNT-113 새 대여를 막는 요금은 반영될 때까지 1시간마다 다시 보낸다")
    void resendsBlockingHourly() {
        fees.addRental(RENTAL, 1000);

        for (int hours = 0; hours < 4; hours++) {
            moveAndRun(Duration.ofMinutes(10).plusHours(hours), hours + 1);
        }
    }

    @Test
    @DisplayName("F-RNT-22 E3 첫 확정이 반영돼 막기가 풀린 대여의 정정은 하루 한 번으로 늦춘다")
    void resendsCorrectionDaily() {
        fees.addRental(RENTAL, 1000);
        fees.addRevision(RENTAL, 2, 500, START);
        apply(1);

        moveAndRun(Duration.ofMinutes(10), 1);
        moveAndRun(Duration.ofMinutes(70), 2);
        moveAndRun(Duration.ofMinutes(130), 2);
        moveAndRun(Duration.ofMinutes(70).plusDays(1), 3);
    }

    @Test
    @DisplayName("F-RNT-22 E3, D-RNT-184·232 탈퇴가 확정된 대여는 회원 번호를 비워 보내고, 막지 않으므로 하루 한 번으로 늦춘다")
    void resendsWithdrawn() {
        fees.addRental(RENTAL, null, 1000, START);

        moveAndRun(Duration.ofMinutes(10), 1);
        moveAndRun(Duration.ofMinutes(70), 2);
        moveAndRun(Duration.ofMinutes(130), 2);

        assertThat(sent())
                .allSatisfy(event ->
                        assertThat(event.payload().get("userId").isNull()).isTrue());
    }

    @Test
    @DisplayName("F-RNT-22 E3 대여마다 결과가 없는 가장 큰 차수만 보내고, 그 차수가 거절되면 남은 차수를 보낸다")
    void resendsLargestOnly() {
        fees.addRental(RENTAL, 1000);
        fees.addRevision(RENTAL, 2, 500, START);

        moveAndRun(Duration.ofMinutes(10), 1);
        assertThat(sentRevisions()).containsExactly(2);

        applyChargeResult.execute(new ApplyChargeResultCommand(RENTAL, 2, ChargeResult.REJECTED, "X", START));
        moveAndRun(Duration.ofMinutes(11), 2);
        assertThat(sentRevisions()).containsExactly(2, 1);

        apply(1);
        moveAndRun(Duration.ofDays(30), 2);
    }

    @Test
    @DisplayName("F-RNT-22 E3 한 회차에 500건까지, 새 대여를 막는 것부터 보내고 나머지는 다음 회차에 보낸다")
    void sendsBlockingFirstUpToLimit() {
        fees.addMany("001-FREE", 500, 0, START.minusHours(1));
        fees.addRental(RENTAL, 1000);

        moveAndRun(Duration.ofMinutes(10), 500);
        assertThat(sent().getFirst().messageKey()).isEqualTo(RENTAL);

        moveAndRun(Duration.ofMinutes(11), 501);
        assertThat(sent()).extracting(OutboxEvents.Saved::messageKey).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("F-RNT-22 E3 한 건을 보내지 못해도 나머지는 보내고 실패를 알린다. 실패한 것은 다음 회차에 다시 한다")
    void continuesAfterFailure() {
        fees.addRental(RENTAL, 1000);
        fees.addRental("001-R2", 1000);
        doThrow(new IllegalStateException("시험"))
                .doCallRealMethod()
                .when(events)
                .publishConfirmed(argThat(fee -> fee != null && fee.rentalId().equals(RENTAL)));

        clock.advance(Duration.ofMinutes(10));
        assertThatThrownBy(() -> resendUnsettledFees.execute()).hasMessage("시험");
        assertThat(sent()).extracting(OutboxEvents.Saved::messageKey).containsExactly("001-R2");

        moveAndRun(Duration.ofMinutes(11), 2);
        assertThat(sent()).extracting(OutboxEvents.Saved::messageKey).containsExactly("001-R2", RENTAL);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-22 E3 두 pod가 함께 돌아도 같은 요금을 두 번 보내지 않는다")
    void sendsOnce() {
        fees.addRental(RENTAL, 1000);
        fees.addRental("001-R2", 0);
        clock.advance(Duration.ofMinutes(10));

        var outcomes = ConcurrentCalls.twice(() -> {
            resendUnsettledFees.execute();
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(sent()).extracting(OutboxEvents.Saved::messageKey).containsExactlyInAnyOrder(RENTAL, "001-R2");
        assertThat(fixture.texts("SELECT send_count::text FROM rental_fee")).containsOnly("2");
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-22 결과 반영과 다시 보내기가 겹쳐도 다시 보낼 시각이 되살아나지 않는다")
    void doesNotReviveAfterResult() {
        fees.addRental(RENTAL, 1000);
        clock.advance(Duration.ofMinutes(10));

        var outcomes = ConcurrentCalls.together(
                () -> {
                    resendUnsettledFees.execute();
                    return true;
                },
                () -> {
                    apply(1);
                    return true;
                });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fees.results(RENTAL)).containsExactly("1 APPLIED");
        assertThat(fixture.row("SELECT next_send_at FROM rental_fee")).containsEntry("next_send_at", null);
    }

    private void apply(int revision) {
        applyChargeResult.execute(new ApplyChargeResultCommand(RENTAL, revision, ChargeResult.APPLIED, null, START));
    }

    /** @param sinceStart 확정한 09:00부터 지난 시간 */
    private void moveAndRun(Duration sinceStart, int expectedTotal) {
        clock.moveTo(START.plus(sinceStart).toZonedDateTime());
        resendUnsettledFees.execute();
        assertThat(sent()).hasSize(expectedTotal);
    }

    private List<OutboxEvents.Saved> sent() {
        return OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-02");
    }

    private List<Integer> sentRevisions() {
        return sent().stream()
                .map(event -> event.payload().get("feeRevision").asInt())
                .toList();
    }
}
