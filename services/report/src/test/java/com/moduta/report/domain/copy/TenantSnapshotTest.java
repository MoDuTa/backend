package com.moduta.report.domain.copy;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TenantSnapshotTest {

    private static final Instant NOW = Instant.parse("2026-12-24T01:00:00Z");

    @Test
    @DisplayName("F-RPT-08 R-RPT-01 예정만 ENDED일 때는 종료로 보지 않고, 현재 상태가 ENDED이고 appliedNo 이상일 때만 종료 반영 완료로 판정한다")
    void checksEndedAndEndReflectedByCurrentStatusAndAppliedNo() {
        TenantSnapshot scheduledOnly = TenantSnapshot.create(
                TenantStatus.ACTIVE, 1L, NOW, NOW, 2L, 10L, TenantStatus.ENDED, NOW.plusSeconds(3600));

        assertThat(scheduledOnly.isEnded()).isFalse();
        assertThat(scheduledOnly.isEndReflected(1L)).isFalse();
        assertThat(scheduledOnly.getScheduledStatus()).isEqualTo(TenantStatus.ENDED);

        TenantSnapshot ended =
                TenantSnapshot.create(TenantStatus.ENDED, 3L, NOW.plusSeconds(3600), NOW, 3L, null, null, null);

        assertThat(ended.isEnded()).isTrue();
        assertThat(ended.isEndReflected(3L)).isTrue();
        assertThat(ended.isEndReflected(4L)).isFalse();
    }
}
