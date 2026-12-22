package com.moduta.common.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 판정값은 '대여 시작 가능' 하나를 쓰는 rental처럼 둔다. */
class TenantStatusCopyTest {

    private static final Instant T0 = Instant.parse("2026-12-22T00:00:00Z");
    private static final AppliedTenantStatus<Boolean> ACTIVE =
            new AppliedTenantStatus<>(3, TenantStatus.ACTIVE, T0, true);
    private static final TenantStatusCopy<Boolean> COPY = new TenantStatusCopy<>(3, ACTIVE, null);

    private static TenantReservation<Boolean> pauseAt(long no) {
        return new TenantReservation<>(no, TenantStatus.PAUSED, T0.plusSeconds(60), false);
    }

    private static TenantStatusChange<Boolean> schedule(
            TenantStatusChange.Type type, long no, @Nullable TenantReservation<Boolean> left) {
        return new TenantStatusChange<>(type, no, ACTIVE, left);
    }

    private static TenantStatusChange<Boolean> pause(long no) {
        return new TenantStatusChange<>(
                TenantStatusChange.Type.APPLY, no, new AppliedTenantStatus<>(no, TenantStatus.PAUSED, T0, false), null);
    }

    @Test
    @DisplayName("공통 설계 8장 예정 등록·교체·취소는 예정만 바꾸고 현재 상태와 후속 처리는 그대로 둔다")
    void changesOnlyReservation() {
        var scheduled = COPY.apply(schedule(TenantStatusChange.Type.SCHEDULE, 4, pauseAt(4)));
        assertThat(scheduled.copy()).isEqualTo(new TenantStatusCopy<>(4, ACTIVE, pauseAt(4)));
        assertThat(scheduled.isApplied()).isFalse();

        var replaced = scheduled.copy().apply(schedule(TenantStatusChange.Type.REPLACE, 5, pauseAt(5)));
        assertThat(replaced.copy().reservation()).isEqualTo(pauseAt(5));

        var cancelled = replaced.copy().apply(schedule(TenantStatusChange.Type.CANCEL, 6, null));
        assertThat(cancelled.copy()).isEqualTo(new TenantStatusCopy<>(6, ACTIVE, null));
    }

    @Test
    @DisplayName("공통 설계 8장 적용 확정이면 현재 상태를 바꾸고 후속 처리를 한다")
    void appliesStatus() {
        var result = COPY.apply(pause(4));

        assertThat(result.copy().current()).isEqualTo(pause(4).applied());
        assertThat(result.isApplied()).isTrue();
    }

    @Test
    @DisplayName("EV-TNT-02 적용 확정이 다음 예정보다 늦게 와도 현재 상태는 반영하고 새 예정은 남긴다")
    void keepsNewerReservationOnLateApply() {
        var newer = COPY.apply(schedule(TenantStatusChange.Type.SCHEDULE, 5, pauseAt(5)))
                .copy();

        var result = newer.apply(pause(4));

        assertThat(result.isApplied()).isTrue();
        assertThat(result.copy()).isEqualTo(new TenantStatusCopy<>(5, pause(4).applied(), pauseAt(5)));
    }

    @Test
    @DisplayName("EV-TNT-02 같은 변경이 다시 오거나 오래된 변경이 오면 버린다")
    void ignoresOldChange() {
        var paused = COPY.apply(pause(4)).copy();

        assertThat(paused.apply(pause(4)).isChanged()).isFalse();
        assertThat(paused.apply(schedule(TenantStatusChange.Type.SCHEDULE, 2, pauseAt(2)))
                        .copy())
                .isEqualTo(paused);
    }

    @Test
    @DisplayName("EV-TNT-02 적용 확정이 아닌 변경의 적용 번호가 더 커도 현재 상태는 바꾸지 않는다")
    void doesNotApplyFromSchedule() {
        var change = new TenantStatusChange<>(TenantStatusChange.Type.SCHEDULE, 6, pause(5).applied(), pauseAt(6));

        assertThat(COPY.apply(change).copy().current()).isEqualTo(ACTIVE);
        assertThat(COPY.apply(change).isApplied()).isFalse();
    }

    @Test
    @DisplayName("API-TNT-29 하루 한 번 받은 최신 상태를 적용 확정으로 만들어 현재 상태와 예정을 함께 맞춘다")
    void reconciles() {
        var latest = new TenantStatusChange<>(TenantStatusChange.Type.APPLY, 8, pause(6).applied(), pauseAt(8));

        var result = COPY.apply(latest);

        assertThat(result.copy()).isEqualTo(new TenantStatusCopy<>(8, pause(6).applied(), pauseAt(8)));
    }

    @Test
    @DisplayName("공통 설계 8장 적용 시각이 되면 확정을 받기 전에도 예정으로 막을 수 있다")
    void findsDueReservation() {
        var copy = COPY.apply(schedule(TenantStatusChange.Type.SCHEDULE, 4, pauseAt(4)))
                .copy();

        assertThat(copy.dueReservation(T0.plusSeconds(59))).isEmpty();
        assertThat(copy.dueReservation(T0.plusSeconds(60))).contains(pauseAt(4));
    }
}
