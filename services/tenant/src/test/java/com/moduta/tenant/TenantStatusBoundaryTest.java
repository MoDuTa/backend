package com.moduta.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.moduta.tenant.application.tenant.GetTenantStatus;
import com.moduta.tenant.domain.tenant.TenantQueries;
import com.moduta.tenant.domain.tenant.TenantStatus;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.*;

class TenantStatusBoundaryTest {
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
