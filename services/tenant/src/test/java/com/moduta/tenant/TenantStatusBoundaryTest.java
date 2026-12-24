package com.moduta.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.tenant.application.tenant.GetTenantStatus;
import com.moduta.tenant.domain.TenantError;
import com.moduta.tenant.domain.tenant.TenantQueries;
import com.moduta.tenant.domain.tenant.TenantStatus;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.*;

class TenantStatusBoundaryTest {
    @Test
    @DisplayName("F-TNT-14 준비 전환은 기존 종료 예약을 유지하되 같은 번호나 과거 중지 예약은 거절한다")
    void reservationOrder() {
        var at = Instant.parse("2026-12-23T05:00:00Z");
        var end = new TenantStatus.End(null, null, null);
        var retained = new TenantStatus.Reservation(2, "ENDED", at.plusSeconds(60));
        var ready = new TenantStatus.Applied("READY", 3, at, null);
        assertThat(new TenantStatus("001", ready, 3, retained, null, end).reservation())
                .isEqualTo(retained);
        var active = new TenantStatus.Applied("ACTIVE", 4, at, at);
        for (var invalid : java.util.List.of(
                new TenantStatus.Reservation(4, "ENDED", at), new TenantStatus.Reservation(3, "PAUSED", at))) {
            assertThatThrownBy(() -> new TenantStatus("001", active, 4, invalid, null, end))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(TenantError.TNT_SOURCE_UNAVAILABLE));
        }
    }

    @Test
    @DisplayName("F-TNT-14 지자체 최신 상태 확인은 조회 대기 중 종료 시각이 되면 등록만 막는다")
    void reachedWhileReading() {
        var cutoff = Instant.parse("2026-12-23T05:00:00Z");
        var clock = mock(Clock.class);
        when(clock.instant()).thenReturn(cutoff.minusSeconds(1));
        var queries = mock(TenantQueries.class);
        var before = cutoff.minusSeconds(3600);
        var view = new TenantStatus(
                "001",
                new TenantStatus.Applied("ACTIVE", 3, before, before),
                4,
                new TenantStatus.Reservation(4, "ENDED", cutoff),
                null,
                new TenantStatus.End(null, null, null));
        when(queries.status("001", null)).thenReturn(view).thenAnswer(i -> {
            when(clock.instant()).thenReturn(cutoff);
            return view;
        });
        var useCase = new GetTenantStatus(queries, clock);
        assertThat(useCase.execute("001", null).getFlags().isAssetRegistrationAllowed())
                .isTrue();
        var result = useCase.execute("001", null);
        assertThat(result.getCheckedAt()).isEqualTo(cutoff);
        assertThat(result.getFlags().isAssetRegistrationAllowed()).isFalse();
        assertThat(result.getOperationStatus()).isEqualTo("ACTIVE");
        assertThat(result.getAppliedNo()).isEqualTo(3);
        when(clock.instant()).thenReturn(cutoff.plusSeconds(1));
        assertThat(useCase.execute("001", null).getFlags().isAssetRegistrationAllowed())
                .isFalse();
    }
}
