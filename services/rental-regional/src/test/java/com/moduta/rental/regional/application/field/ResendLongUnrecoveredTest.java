package com.moduta.rental.regional.application.field;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.dto.ApplyRecoveryFailureCommand;
import com.moduta.rental.regional.application.field.dto.ApplyScanCommand;
import com.moduta.rental.regional.application.field.dto.ScanType;
import com.moduta.rental.regional.application.port.LongUnrecoveredEventPort;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@CopyTest
class ResendLongUnrecoveredTest {

    private static final String OTHER_BIKE = "001-000002";

    @Autowired
    ResendLongUnrecovered resendLongUnrecovered;

    @Autowired
    ApplyRecoveryFailure applyRecoveryFailure;

    @Autowired
    ApplyScan applyScan;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @MockitoSpyBean
    LongUnrecoveredEventPort events;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void fail() {
        fail(BIKE, "F1");
    }

    @Test
    @DisplayName("EV-RNT-04 장기 미회수 Y를 10분, 1시간, 1일, 2일, 3일 뒤에 같은 차수와 시각으로 다시 보내고 그친다")
    void resendsByLadder() {
        moveAndRun(Duration.ofMinutes(10).minusSeconds(1), 1);
        moveAndRun(Duration.ofMinutes(10), 2);
        moveAndRun(Duration.ofHours(1).minusSeconds(1), 2);
        moveAndRun(Duration.ofHours(1), 3);
        moveAndRun(Duration.ofDays(1), 4);
        moveAndRun(Duration.ofDays(2), 5);
        moveAndRun(Duration.ofDays(3), 6);
        moveAndRun(Duration.ofDays(30), 6);

        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04"))
                .extracting(OutboxEvents.Saved::payload)
                .containsOnly(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04")
                        .getFirst()
                        .payload());
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("long_resend_at", null);
    }

    @Test
    @DisplayName("EV-RNT-04 주기 작업이 오래 멈췄다 돌면 한 번만 보내고 지난 회차는 건너뛴다")
    void skipsMissed() {
        moveAndRun(Duration.ofHours(30), 2);
        moveAndRun(Duration.ofHours(47), 2);
        moveAndRun(Duration.ofDays(2), 3);
    }

    @Test
    @DisplayName("EV-RNT-04 회수된 자전거는 다시 보내지 않는다")
    void stopsAfterRecovery() {
        applyScan.execute(ApplyScanCommand.builder()
                .bikeNo(BIKE)
                .scanId("S1")
                .scanType(ScanType.RECOVER)
                .scannedAt(START)
                .build());

        moveAndRun(Duration.ofHours(1), 2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04"))
                .extracting(event -> event.payload().get("isLongUnrecovered").asBoolean())
                .containsExactly(true, false);
    }

    @Test
    @DisplayName("EV-RNT-04 한 대를 보내지 못해도 나머지는 보내고 실패를 알린다. 실패한 것은 다음 회차에 다시 한다")
    void continuesAfterFailure() {
        fail(OTHER_BIKE, "F2");
        doThrow(new IllegalStateException("시험"))
                .doCallRealMethod()
                .when(events)
                .publishChanged(
                        argThat(change -> change != null && change.bikeNo().equals(BIKE)), any());

        clock.advance(Duration.ofMinutes(10));
        assertThatThrownBy(() -> resendLongUnrecovered.execute()).hasMessage("시험");
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04")).hasSize(3);
        moveAndRun(Duration.ofMinutes(11), 4);

        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04"))
                .extracting(OutboxEvents.Saved::messageKey)
                .containsExactly(BIKE, OTHER_BIKE, OTHER_BIKE, BIKE);
    }

    @RepeatedTest(10)
    @DisplayName("EV-RNT-04 두 pod가 함께 돌아도 한 번만 보낸다")
    void sendsOnce() {
        clock.advance(Duration.ofMinutes(10));

        var outcomes = ConcurrentCalls.twice(() -> {
            resendLongUnrecovered.execute();
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04")).hasSize(2);
    }

    private void moveAndRun(Duration sinceFailure, int expectedTotal) {
        clock.moveTo(START.plus(sinceFailure).toZonedDateTime());
        resendLongUnrecovered.execute();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04")).hasSize(expectedTotal);
    }

    private void fail(String bikeNo, String reportId) {
        applyBikeChange.execute(bike(bikeNo, 1, "ACTIVE"));
        FieldSetup.place(fixture.jdbc(), bikeNo, "UNRECOVERED", null);
        applyRecoveryFailure.execute(ApplyRecoveryFailureCommand.builder()
                .bikeNo(bikeNo)
                .failureReportId(reportId)
                .taskId("T1")
                .reportedAt(START.minusMinutes(5))
                .build());
    }
}
