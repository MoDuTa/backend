package com.moduta.report.domain.copy;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TenantSnapshotTest {

    private static final Instant NOW = Instant.parse("2026-12-24T01:00:00Z");

    @Test
    @DisplayName("F-RPT-08 R-RPT-01 예정 등록만으로는 현재 상태가 바뀌지 않고 적용 확정 번호가 클 때만 종료로 바뀐다")
    void reservationDoesNotChangeCurrentStatusUntilApplied() {
        TenantSnapshot snapshot = TenantSnapshot.create(TenantStatus.ACTIVE, 1L, NOW, NOW, 1L, null, null, null);

        boolean scheduled = snapshot.applyUpdate(
                false,
                TenantStatus.ACTIVE,
                1L,
                NOW,
                2L,
                10L,
                TenantStatus.ENDED,
                NOW.plusSeconds(3600),
                NOW.plusSeconds(10));

        assertThat(scheduled).isTrue();
        assertThat(snapshot.isEnded()).isFalse();
        assertThat(snapshot.getScheduledStatus()).isEqualTo(TenantStatus.ENDED);

        boolean applied = snapshot.applyUpdate(
                true, TenantStatus.ENDED, 3L, NOW.plusSeconds(3600), 3L, null, null, null, NOW.plusSeconds(3601));

        assertThat(applied).isTrue();
        assertThat(snapshot.isEnded()).isTrue();
        assertThat(snapshot.isEndReflected(3L)).isTrue();
        assertThat(snapshot.isEndReflected(4L)).isFalse();
        assertThat(snapshot.getReservationNo()).isNull();
    }

    @Test
    @DisplayName("F-RPT-08 E1 오래된 변경 번호와 적용 번호는 무시한다")
    void ignoresStaleChanges() {
        TenantSnapshot snapshot = TenantSnapshot.create(TenantStatus.ACTIVE, 5L, NOW, NOW, 7L, null, null, null);

        boolean changed = snapshot.applyUpdate(
                true,
                TenantStatus.PAUSED,
                4L,
                NOW.minusSeconds(60),
                6L,
                9L,
                TenantStatus.ENDED,
                NOW.plusSeconds(60),
                NOW.plusSeconds(5));

        assertThat(changed).isFalse();
        assertThat(snapshot.getCurrentStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(snapshot.getLatestChangeNo()).isEqualTo(7L);
    }
}
