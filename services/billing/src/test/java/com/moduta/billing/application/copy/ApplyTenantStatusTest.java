package com.moduta.billing.application.copy;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.domain.copy.TenantName;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantReservation;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class ApplyTenantStatusTest {

    private static final String JOBS =
            "SELECT tenant_id || ' ' || applied_no || ' ' || notice_status || ' ' || job_status FROM closure_notice_job ORDER BY 1";

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    ApplyTenantName applyTenantName;

    @Autowired
    BillingFixture fixture;

    @Test
    @DisplayName("F-BIL-22 1단계 예정 등록·교체·취소는 예정만 바꾸고 알림 작업을 만들지 않는다")
    void changesOnlyReservation() {
        apply("APPLY", 1, applied(1, "ACTIVE"), null);

        apply("SCHEDULE", 2, applied(1, "ACTIVE"), reservation(2, "PAUSED"));
        assertThat(snapshot())
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("is_purchase_allowed", true)
                .containsEntry("latest_change_no", 2L)
                .containsEntry("reservation_no", 2L)
                .containsEntry("scheduled_status", "PAUSED")
                .containsEntry("is_scheduled_purchase_allowed", false);

        apply("REPLACE", 3, applied(1, "ACTIVE"), reservation(3, "ENDED"));
        assertThat(snapshot()).containsEntry("reservation_no", 3L).containsEntry("scheduled_status", "ENDED");

        apply("CANCEL", 4, applied(1, "ACTIVE"), null);
        assertThat(snapshot())
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("applied_no", 1L)
                .containsEntry("latest_change_no", 4L)
                .containsEntry("reservation_no", null)
                .containsEntry("scheduled_at", null);
        assertThat(fixture.texts(JOBS)).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-22 1단계 운영 중지·종료의 적용 확정이면 현재 상태를 바꾸고 적용 번호마다 알림 작업을 한 건 저장한다")
    void savesJobWhenStopped() {
        apply("APPLY", 1, applied(1, "ACTIVE"), null);
        apply("SCHEDULE", 2, applied(1, "ACTIVE"), reservation(2, "PAUSED"));

        apply("APPLY", 3, applied(3, "PAUSED"), null);
        assertThat(snapshot())
                .containsEntry("current_status", "PAUSED")
                .containsEntry("is_purchase_allowed", false)
                .containsEntry("reservation_no", null);
        apply("APPLY", 4, applied(4, "ACTIVE"), null);
        apply("APPLY", 5, applied(5, "ENDED"), null);

        assertThat(fixture.texts(JOBS)).containsExactly("001 3 PAUSED RUNNING", "001 5 ENDED RUNNING");
    }

    @Test
    @DisplayName("F-BIL-22 1단계 다음 예정보다 늦게 온 적용 확정은 현재 상태와 알림 작업에 반영하고 더 최신인 예정은 둔다")
    void appliesLateConfirmation() {
        apply("APPLY", 1, applied(1, "ACTIVE"), null);
        apply("SCHEDULE", 4, applied(3, "PAUSED"), reservation(4, "ENDED"));
        assertThat(snapshot()).containsEntry("current_status", "ACTIVE");

        apply("APPLY", 3, applied(3, "PAUSED"), null);

        assertThat(snapshot())
                .containsEntry("current_status", "PAUSED")
                .containsEntry("applied_no", 3L)
                .containsEntry("latest_change_no", 4L)
                .containsEntry("reservation_no", 4L);
        assertThat(fixture.texts(JOBS)).containsExactly("001 3 PAUSED RUNNING");
    }

    @Test
    @DisplayName("F-BIL-22 1단계 처음 받은 변경이 예정이면 함께 온 현재 상태로 사본을 만들고, 이미 중지된 지자체면 알림 작업도 저장한다")
    void createsFromReservation() {
        apply("001", "SCHEDULE", 2, applied(1, "ACTIVE"), reservation(2, "PAUSED"));
        apply("002", "SCHEDULE", 5, applied(4, "PAUSED"), reservation(5, "ENDED"));

        assertThat(snapshot()).containsEntry("current_status", "ACTIVE").containsEntry("reservation_no", 2L);
        assertThat(fixture.texts(JOBS)).containsExactly("002 4 PAUSED RUNNING");
    }

    @Test
    @DisplayName("F-BIL-22 E1 번호가 사본보다 크지 않으면 사본도 알림 작업도 바뀌지 않는다")
    void ignoresOld() {
        apply("APPLY", 3, applied(3, "PAUSED"), null);
        apply("APPLY", 5, applied(5, "ACTIVE"), null);
        var before = snapshot();

        apply("APPLY", 5, applied(5, "ACTIVE"), null);
        apply("APPLY", 3, applied(3, "PAUSED"), null);
        apply("SCHEDULE", 4, applied(3, "PAUSED"), reservation(4, "ENDED"));

        assertThat(snapshot()).isEqualTo(before);
        assertThat(fixture.texts(JOBS)).containsExactly("001 3 PAUSED RUNNING");
    }

    @Test
    @DisplayName("F-BIL-22 EV-TNT-03 정보 변경 번호가 클 때만 이름을 고치고, 상태보다 먼저 온 이름은 이름만 저장한다")
    void changesName() {
        applyTenantName.execute(TenantName.of("001", "가람시", 2L));
        assertThat(snapshot()).containsEntry("tenant_name", "가람시").containsEntry("current_status", null);

        apply("APPLY", 1, applied(1, "PAUSED"), null);
        applyTenantName.execute(TenantName.of("001", "옛 이름", 1L));
        applyTenantName.execute(TenantName.of("001", "같은 번호", 2L));
        assertThat(snapshot()).containsEntry("tenant_name", "가람시").containsEntry("current_status", "PAUSED");
        assertThat(fixture.texts(JOBS)).containsExactly("001 1 PAUSED RUNNING");

        applyTenantName.execute(TenantName.of("001", "가람특례시", 3L));
        assertThat(snapshot()).containsEntry("tenant_name", "가람특례시").containsEntry("info_change_no", 3L);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-22 1단계 같은 적용 확정이 두 pod에 함께 와도 알림 작업은 한 건이다")
    void savesOneJobWhenConcurrent() {
        assertThat(ConcurrentCalls.twice(() -> {
                    apply("APPLY", 3, applied(3, "PAUSED"), null);
                    return true;
                }))
                .extracting(ConcurrentCalls.Outcome::error)
                .containsOnlyNulls();

        assertThat(fixture.texts(JOBS)).containsExactly("001 3 PAUSED RUNNING");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-22 1단계 처음 받은 이름·예정·적용 확정이 겹쳐도 모두 반영된다")
    void mergesConcurrentFirstChanges() {
        List<ConcurrentCalls.Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> {
                    applyTenantName.execute(TenantName.of("001", "가람시", 1L));
                    apply("SCHEDULE", 4, applied(3, "PAUSED"), reservation(4, "ENDED"));
                    return true;
                },
                () -> {
                    apply("APPLY", 3, applied(3, "PAUSED"), null);
                    return true;
                });

        assertThat(outcomes).extracting(ConcurrentCalls.Outcome::error).containsOnlyNulls();
        assertThat(snapshot())
                .containsEntry("tenant_name", "가람시")
                .containsEntry("applied_no", 3L)
                .containsEntry("reservation_no", 4L);
        assertThat(fixture.texts(JOBS)).containsExactly("001 3 PAUSED RUNNING");
    }

    private void apply(
            String type,
            long changeNo,
            AppliedTenantStatus<Boolean> applied,
            @Nullable TenantReservation<Boolean> reservation) {
        apply("001", type, changeNo, applied, reservation);
    }

    private void apply(
            String tenantId,
            String type,
            long changeNo,
            AppliedTenantStatus<Boolean> applied,
            @Nullable TenantReservation<Boolean> reservation) {
        applyTenantStatus.execute(TenantStatusUpdate.fromEvent(tenantId, type, changeNo, applied, reservation));
    }

    private static AppliedTenantStatus<Boolean> applied(long appliedNo, String status) {
        return TenantStatusUpdate.applied(appliedNo, status, START.plusHours(appliedNo), status.equals("ACTIVE"));
    }

    private static TenantReservation<Boolean> reservation(long reservationNo, String status) {
        return TenantStatusUpdate.reservation(reservationNo, status, START.plusDays(reservationNo), false);
    }

    private Map<String, Object> snapshot() {
        return fixture.row("SELECT * FROM tenant_snapshot WHERE tenant_id = '001'");
    }
}
