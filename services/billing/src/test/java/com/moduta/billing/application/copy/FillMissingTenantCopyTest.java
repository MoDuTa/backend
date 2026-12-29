package com.moduta.billing.application.copy;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.port.TenantPort;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class FillMissingTenantCopyTest {

    @Autowired
    TenantPort tenantPort;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    MovableClock clock;

    @Autowired
    BillingFixture fixture;

    private FillMissingTenantCopy fillMissingTenantCopy;

    /** 마지막으로 물은 시각을 기억하므로 시험마다 새로 만든다. */
    @BeforeEach
    void create() {
        fillMissingTenantCopy = new FillMissingTenantCopy(tenantPort, applyTenantStatus, clock);
    }

    @Test
    @DisplayName("F-BIL-22 4단계·D-BIL-61 사본에 없는 지자체의 상태를 tenant에 물어 채운다")
    void fills() {
        when(tenantPort.findStatus("001")).thenReturn(Optional.of(status()));

        fillMissingTenantCopy.execute("001");

        assertThat(fixture.row("SELECT * FROM tenant_snapshot"))
                .containsEntry("tenant_id", "001")
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("is_purchase_allowed", true)
                .containsEntry("applied_no", 1L);
    }

    @Test
    @DisplayName("F-BIL-22 4단계 같은 지자체는 1분에 한 번만 묻고, 다른 지자체는 따로 묻는다")
    void asksOncePerMinute() {
        when(tenantPort.findStatus("001")).thenReturn(Optional.empty());

        fillMissingTenantCopy.execute("001");
        clock.advance(Duration.ofSeconds(59));
        fillMissingTenantCopy.execute("001");
        fillMissingTenantCopy.execute("002");
        verify(tenantPort, times(1)).findStatus("001");
        verify(tenantPort, times(1)).findStatus("002");

        clock.advance(Duration.ofSeconds(1));
        fillMissingTenantCopy.execute("001");
        verify(tenantPort, times(2)).findStatus("001");
        assertThat(fixture.count("tenant_snapshot")).isZero();
    }

    @Test
    @DisplayName("F-BIL-22 4단계·D-BIL-61 같은 지자체의 요청 둘이 겹쳐, 시각을 읽은 순서와 등록하는 순서가 엇갈려도 한 번만 묻는다")
    void asksOnceWhenOverlapped() throws InterruptedException {
        Clock overlapping = mock(Clock.class);
        fillMissingTenantCopy = new FillMissingTenantCopy(tenantPort, applyTenantStatus, overlapping);
        Thread later = new Thread(() -> fillMissingTenantCopy.execute("001"));
        when(tenantPort.findStatus("001")).thenReturn(Optional.empty());
        when(overlapping.instant())
                .thenAnswer(call -> {
                    // 먼저 시각을 읽은 쪽이 멈춘 사이 나중 요청이 끝나거나, 먼저 온 쪽을 기다린다
                    later.start();
                    await().until(() ->
                            later.getState() == Thread.State.TERMINATED || later.getState() == Thread.State.BLOCKED);
                    return START.toInstant();
                })
                .thenReturn(START.toInstant().plusMillis(1));

        fillMissingTenantCopy.execute("001");
        later.join();

        verify(tenantPort, times(1)).findStatus("001");
    }

    @Test
    @DisplayName("F-BIL-22 4단계 tenant가 응답하지 않으면 사본을 비워 두고, 1분 뒤 요청에서 다시 묻는다")
    void asksAgainAfterFailure() {
        when(tenantPort.findStatus("001"))
                .thenThrow(RemoteCallException.noResponse("tenant", new IOException()))
                .thenReturn(Optional.of(status()));

        fillMissingTenantCopy.execute("001");
        assertThat(fixture.count("tenant_snapshot")).isZero();

        clock.advance(Duration.ofMinutes(1));
        fillMissingTenantCopy.execute("001");
        assertThat(fixture.count("tenant_snapshot")).isOne();
        verify(tenantPort, never()).listTenants();
    }

    private static TenantStatusUpdate status() {
        return TenantStatusUpdate.fromSource(
                "001", 1L, TenantStatusUpdate.applied(1L, "ACTIVE", START.minusDays(1), true), null);
    }
}
