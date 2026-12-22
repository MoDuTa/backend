package com.moduta.station.domain.copy;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.station.domain.copy.TenantSnapshot.Change;
import com.moduta.station.domain.copy.TenantSnapshot.Current;
import com.moduta.station.domain.copy.TenantSnapshot.Decision;
import com.moduta.station.domain.copy.TenantSnapshot.Kind;
import com.moduta.station.domain.copy.TenantSnapshot.Reservation;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-12 지자체 상태·정보 변경 반영. 적용 번호와 예정 변경 번호의 독립적인 순서를 검증한다. */
class TenantSnapshotTest {
    private static final Instant WHEN = Instant.parse("2026-12-20T12:00:00Z");
    private static final JsonNode FLAGS = JsonMapper.builder().build().createObjectNode();
    private static final Current ACTIVE = new Current("ACTIVE", FLAGS, 3, WHEN, null);
    private static final Current PAUSED = new Current("PAUSED", FLAGS, 5, WHEN, null);
    private static final Reservation NEXT = new Reservation(6, "ENDED", FLAGS, WHEN);
    private static final TenantSnapshot BEFORE = new TenantSnapshot(ACTIVE, 3, null);

    @Test
    @DisplayName("F-STN-12 기본 예정 등록·교체·취소는 실제 적용과 관계없이 마지막 예정 전체를 반영한다")
    void scheduleReplaceAndCancel() {
        var first = new Reservation(4, "PAUSED", FLAGS, WHEN);
        var scheduled = BEFORE.apply(new Change(ACTIVE, 4, first, Kind.SCHEDULE, null, null));
        var replaced = scheduled.snapshot().apply(new Change(ACTIVE, 6, NEXT, Kind.REPLACE, null, 5L));
        assertThat(replaced.needsReconciliation()).isFalse();
        assertThat(replaced.snapshot()).isEqualTo(new TenantSnapshot(ACTIVE, 6, NEXT));
        var cancelled = replaced.snapshot().apply(new Change(ACTIVE, 7, null, Kind.CANCEL, null, 6L));
        assertThat(cancelled.snapshot()).isEqualTo(new TenantSnapshot(ACTIVE, 7, null));
    }

    @Test
    @DisplayName("F-STN-12 E1 뒤늦은 적용은 새 예약을 지우지 않고 같은 적용 번호의 중복은 무시한다")
    void lateApplyPreservesNewerReservation() {
        Decision missing = BEFORE.apply(new Change(PAUSED, 6, NEXT, Kind.SCHEDULE, null, null));
        assertThat(missing.needsReconciliation()).isTrue();
        assertThat(missing.snapshot().current()).isEqualTo(ACTIVE);
        Change change = new Change(PAUSED, 5, null, Kind.APPLY, 3L, 4L);
        Decision late = missing.snapshot().apply(change);
        assertThat(late.snapshot()).isEqualTo(new TenantSnapshot(PAUSED, 6, NEXT));
        assertThat(late.needsReconciliation()).isFalse();
        assertThat(late.snapshot().apply(change)).isEqualTo(new Decision(late.snapshot(), false, false));
    }

    @Test
    @DisplayName("F-STN-12 E1·E2 같은 적용 번호의 내용 충돌은 대조하고 과거 원본은 덮어쓰지 않는다")
    void checksConflictsWithoutRegressing() {
        Current other = new Current("READY", FLAGS, 3, WHEN, null);
        assertThat(BEFORE.apply(new Change(other, 3, null, Kind.APPLY, 2L, null)))
                .isEqualTo(new Decision(BEFORE, false, true));
        var later = new TenantSnapshot(PAUSED, 6, NEXT);
        assertThat(later.apply(new Change(ACTIVE, 3, null, Kind.SOURCE, null, null)))
                .isEqualTo(new Decision(later, false, false));
        var restored = new TenantSnapshot(ACTIVE, 6, NEXT).apply(new Change(PAUSED, 5, null, Kind.SOURCE, null, null));
        assertThat(restored.snapshot()).isEqualTo(later);
    }

    @Test
    @DisplayName("F-STN-12 같은 최신 변경 번호와 예정으로 누락된 현재 상태만 원본에서 복구한다")
    void sourceRestoresMissedApplyWithoutReplacingReservation() {
        var missed = new TenantSnapshot(ACTIVE, 6, NEXT);
        var source = new Change(PAUSED, 6, NEXT, Kind.SOURCE, null, null);
        assertThat(missed.apply(source)).isEqualTo(new Decision(new TenantSnapshot(PAUSED, 6, NEXT), true, false));
    }

    @Test
    @DisplayName("F-STN-12 E2 최초 예정은 원본을 먼저 대조하고, 적용 누락이 있어도 종료는 즉시 확정한다")
    void endIsIrreversible() {
        var empty = new TenantSnapshot(null, 0, null);
        assertThat(empty.apply(new Change(PAUSED, 6, NEXT, Kind.SCHEDULE, null, null)))
                .isEqualTo(new Decision(empty, false, true));
        var ended = new Current("ENDED", FLAGS, 7, WHEN, WHEN);
        var decision = BEFORE.apply(new Change(ended, 7, null, Kind.APPLY, 5L, 6L));
        assertThat(decision.needsReconciliation()).isTrue();
        assertThat(decision.snapshot().current()).isEqualTo(ended);
        var reopen = new Current("ACTIVE", FLAGS, 8, WHEN, null);
        assertThat(decision.snapshot()
                        .apply(new Change(reopen, 8, null, Kind.SOURCE, null, null))
                        .hasChanged())
                .isFalse();
    }
}
