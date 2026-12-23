package com.moduta.rental.regional.application.copy;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.stopAt;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.tenantEvent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class CheckDelayedTenantStatusTest {

    private static final TenantReservation<Boolean> STOP = stopAt(4, "PAUSED", START.plusMinutes(10));

    @Autowired
    CheckDelayedTenantStatus checkDelayedTenantStatus;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    TenantPort tenantPort;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void schedule() {
        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));
        applyTenantStatus.execute(tenantEvent("SCHEDULE", 4, 3, "ACTIVE", STOP));
    }

    @Test
    @DisplayName("F-RNT-28 7단계 적용 시각에서 5분이 지나기 전에는 묻지 않는다")
    void waitsFiveMinutes() {
        clock.advance(Duration.ofMinutes(15).minusSeconds(1));

        checkDelayedTenantStatus.execute();

        verify(tenantPort, never()).getStatus(any());
    }

    @Test
    @DisplayName("F-RNT-28 7단계 확정이 5분 넘게 늦으면 예약 번호로 물어 1단계와 같이 반영하고 알림과 회신도 보낸다")
    void appliesAnswer() {
        fixture.addRental("001-R1", "001-000001", "U1", "RIDING");
        when(tenantPort.getStatus(4L)).thenReturn(source(5, 5, "PAUSED", null));
        clock.advance(Duration.ofMinutes(15));

        checkDelayedTenantStatus.execute();
        checkDelayedTenantStatus.execute();

        verify(tenantPort, times(1)).getStatus(4L);
        assertThat(snapshot()).containsEntry("current_status", "PAUSED").containsEntry("reservation_no", null);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-07")).hasSize(1);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-13")).hasSize(3);
    }

    @Test
    @DisplayName("F-RNT-28 7단계 tenant에서도 아직 예정이면 한 번만 묻고, 예정이 바뀌면 새 예정을 다시 묻는다")
    void asksOncePerReservation() {
        when(tenantPort.getStatus(4L)).thenReturn(source(4, 3, "ACTIVE", STOP));
        clock.advance(Duration.ofMinutes(15));
        checkDelayedTenantStatus.execute();
        checkDelayedTenantStatus.execute();
        verify(tenantPort, times(1)).getStatus(4L);
        assertThat(snapshot().get("schedule_asked_at")).isNotNull();

        TenantReservation<Boolean> next = stopAt(5, "PAUSED", START.plusMinutes(10));
        applyTenantStatus.execute(tenantEvent("REPLACE", 5, 3, "ACTIVE", next));
        assertThat(snapshot()).containsEntry("schedule_asked_at", null);
        when(tenantPort.getStatus(5L)).thenReturn(source(5, 3, "ACTIVE", next));
        checkDelayedTenantStatus.execute();
        verify(tenantPort, times(1)).getStatus(5L);
    }

    @Test
    @DisplayName("F-RNT-28 7단계 tenant가 응답하지 않으면 사본을 그대로 두고 다음 주기에 다시 묻는다")
    void retriesNextTime() {
        when(tenantPort.getStatus(4L)).thenThrow(new IllegalStateException("응답 없음"));
        clock.advance(Duration.ofMinutes(15));

        checkDelayedTenantStatus.execute();
        assertThat(snapshot())
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("reservation_no", 4L)
                .containsEntry("schedule_asked_at", null);

        doReturn(source(5, 5, "PAUSED", null)).when(tenantPort).getStatus(4L);
        clock.advance(Duration.ofMinutes(1));
        checkDelayedTenantStatus.execute();
        assertThat(snapshot()).containsEntry("current_status", "PAUSED");
    }

    @RepeatedTest(10)
    @DisplayName("D-RNT-140 두 pod가 함께 확인해도 알림과 회신은 한 번이다")
    void appliesOnce() {
        fixture.addRental("001-R1", "001-000001", "U1", "RIDING");
        when(tenantPort.getStatus(4L)).thenReturn(source(5, 5, "PAUSED", null));
        clock.advance(Duration.ofMinutes(15));

        var outcomes = ConcurrentCalls.twice(() -> {
            checkDelayedTenantStatus.execute();
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-07")).hasSize(1);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-13")).hasSize(3);
    }

    private static TenantStatusUpdate source(
            long latestChangeNo, long appliedNo, String status, TenantReservation<Boolean> reservation) {
        return TenantStatusUpdate.fromSource(
                latestChangeNo,
                TenantStatusUpdate.applied(appliedNo, status, START, status.equals("ACTIVE")),
                reservation,
                null);
    }

    private Map<String, Object> snapshot() {
        return fixture.row("SELECT * FROM tenant_snapshot");
    }
}
