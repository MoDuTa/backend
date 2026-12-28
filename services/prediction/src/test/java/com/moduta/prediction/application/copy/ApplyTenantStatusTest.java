package com.moduta.prediction.application.copy;

import static com.moduta.prediction.PredictionTestConfig.planned;
import static com.moduta.prediction.PredictionTestConfig.tenant;
import static com.moduta.prediction.PredictionTestConfig.tenantEvent;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

@PredictionTest
class ApplyTenantStatusTest {

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    Rows rows;

    @Test
    @DisplayName("F-PRD-04 2단계 예정 등록·교체·취소는 예정과 최신 변경 번호만 바꾸고 현재 상태는 둔다")
    void changesScheduleOnly() {
        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));

        applyTenantStatus.execute(tenantEvent("SCHEDULE", 4, 3, "ACTIVE", planned(4, "PAUSED")));
        assertThat(snapshot())
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("applied_no", 3L)
                .containsEntry("latest_change_no", 4L)
                .containsEntry("reservation_no", 4L)
                .containsEntry("scheduled_status", "PAUSED");

        applyTenantStatus.execute(tenantEvent("REPLACE", 5, 3, "ACTIVE", planned(5, "ENDED")));
        assertThat(snapshot()).containsEntry("reservation_no", 5L).containsEntry("scheduled_status", "ENDED");

        applyTenantStatus.execute(tenantEvent("CANCEL", 6, 3, "ACTIVE", null));
        assertThat(snapshot())
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("latest_change_no", 6L)
                .containsEntry("reservation_no", null)
                .containsEntry("scheduled_at", null);
    }

    @ParameterizedTest
    @CsvSource({"REGISTERED, false", "READY, false", "ACTIVE, true", "PAUSED, true", "ENDED, false"})
    @DisplayName("F-PRD-04 2단계 적용 확정이면 현재 상태를 바꾼다. 활성과 운영 중지만 예측 갱신 대상이다(R-PRD-01)")
    void appliesStatus(String status, boolean isRefreshTarget) {
        applyTenantStatus.execute(tenantEvent("SCHEDULE", 4, 3, "ACTIVE", planned(4, "PAUSED")));

        applyTenantStatus.execute(tenantEvent("APPLY", 5, 5, status, null));

        assertThat(snapshot())
                .containsEntry("current_status", status)
                .containsEntry("is_refresh_target", isRefreshTarget)
                .containsEntry("applied_no", 5L)
                .containsEntry("reservation_no", null);
    }

    @Test
    @DisplayName("F-PRD-04 E2 이미 반영한 번호 이하는 무시한다. 늦게 온 적용 확정은 현재 상태만 바꾸고 더 새로운 예정은 둔다")
    void comparesSeparately() {
        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));
        applyTenantStatus.execute(tenantEvent("SCHEDULE", 6, 5, "PAUSED", planned(6, "ENDED")));
        assertThat(snapshot()).containsEntry("current_status", "ACTIVE");

        assertThat(applyTenantStatus.execute(tenantEvent("APPLY", 5, 5, "PAUSED", null)))
                .isTrue();
        assertThat(applyTenantStatus.execute(tenantEvent("SCHEDULE", 4, 3, "ACTIVE", planned(4, "PAUSED"))))
                .isFalse();
        assertThat(applyTenantStatus.execute(tenant(3, "ACTIVE"))).isFalse();

        assertThat(snapshot())
                .containsEntry("current_status", "PAUSED")
                .containsEntry("applied_no", 5L)
                .containsEntry("latest_change_no", 6L)
                .containsEntry("reservation_no", 6L);
    }

    @Test
    @DisplayName("F-PRD-04 2단계 사본이 없으면 적용 확정이 아니어도 담겨 온 현재 상태로 만들고, 뒤에 온 같은 번호의 적용 확정은 무시한다")
    void createsFromAnyChange() {
        applyTenantStatus.execute(tenantEvent("SCHEDULE", 4, 3, "ACTIVE", planned(4, "PAUSED")));

        assertThat(applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null)))
                .isFalse();

        assertThat(snapshot())
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("is_refresh_target", true)
                .containsEntry("applied_no", 3L)
                .containsEntry("latest_change_no", 4L)
                .containsEntry("reservation_no", 4L);
    }

    @RepeatedTest(10)
    @DisplayName("F-PRD-04 2단계 사본이 없을 때 이벤트와 대조가 함께 와도 앞선 번호만 남는다")
    void createsOnceTogether() {
        var outcomes = ConcurrentCalls.together(
                () -> applyTenantStatus.execute(tenantEvent("APPLY", 5, 5, "PAUSED", null)),
                () -> applyTenantStatus.execute(tenant(3, "ACTIVE")));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(snapshot())
                .containsEntry("current_status", "PAUSED")
                .containsEntry("applied_no", 5L)
                .containsEntry("latest_change_no", 5L);
    }

    private Map<String, Object> snapshot() {
        return rows.row("SELECT * FROM tenant_snapshot");
    }
}
