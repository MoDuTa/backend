package com.moduta.prediction.application.copy;

import static com.moduta.prediction.PredictionTestConfig.tenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.application.port.TenantPort;
import com.moduta.prediction.domain.copy.TenantSnapshotRepository;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@PredictionTest
class RestoreTenantCopyTest {

    @Autowired
    TenantSnapshotRepository snapshots;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    TenantPort tenantPort;

    @Autowired
    MovableClock clock;

    @Autowired
    Rows rows;

    private RestoreTenantCopy restoreTenantCopy;

    /** 물은 시각을 메모리에 두므로 시험마다 새로 뜬 pod로 본다. */
    @BeforeEach
    void startPod() {
        restoreTenantCopy = new RestoreTenantCopy(snapshots, tenantPort, applyTenantStatus, clock);
    }

    @Test
    @DisplayName("F-PRD-04 2단계 지자체 사본이 없으면 tenant에 바로 한 번 물어 만들고, 있으면 묻지 않는다(D-PRD-13)")
    void asksOnce() {
        when(tenantPort.getStatus()).thenReturn(tenant(3, "ACTIVE"));

        restoreTenantCopy.execute();
        restoreTenantCopy.execute();

        verify(tenantPort, times(1)).getStatus();
        assertThat(rows.row("SELECT * FROM tenant_snapshot")).containsEntry("current_status", "ACTIVE");
    }

    @Test
    @DisplayName("F-PRD-04 2단계 이미 사본이 있으면 묻지 않는다")
    void skipsWhenCopied() {
        applyTenantStatus.execute(tenant(3, "ACTIVE"));

        restoreTenantCopy.execute();

        verify(tenantPort, never()).getStatus();
    }

    @Test
    @DisplayName("F-PRD-04 2단계 tenant가 응답하지 않으면 10분 동안 다시 묻지 않고, 지나면 다시 묻는다")
    void waitsAfterFailure() {
        when(tenantPort.getStatus()).thenThrow(new IllegalStateException("응답 없음"));

        restoreTenantCopy.execute();
        clock.advance(Duration.ofMinutes(10).minusSeconds(1));
        restoreTenantCopy.execute();
        verify(tenantPort, times(1)).getStatus();
        assertThat(rows.count("tenant_snapshot")).isZero();

        doReturn(tenant(3, "ACTIVE")).when(tenantPort).getStatus();
        clock.advance(Duration.ofSeconds(1));
        restoreTenantCopy.execute();
        verify(tenantPort, times(2)).getStatus();
        assertThat(rows.count("tenant_snapshot")).isOne();
    }
}
