package com.moduta.report.domain.copy;

import com.moduta.common.tenant.TenantStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-RPT-08 이 지역의 지자체 상태 사본과 예정 한 건(tenant_snapshot 테이블). */
@Getter
@Entity
@Table(name = "tenant_snapshot")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TenantSnapshot {

    public static final short SINGLETON_ID = 1;

    @Id
    @Column(name = "singleton_id", nullable = false)
    private short singletonId;

    @Enumerated(EnumType.STRING)
    @Column(name = "current_status", length = 16, nullable = false)
    private TenantStatus currentStatus;

    @Column(name = "applied_no", nullable = false)
    private long appliedNo;

    @Column(name = "applied_at", nullable = false)
    private Instant appliedAt;

    @Column(name = "reflected_at", nullable = false)
    private Instant reflectedAt;

    @Column(name = "latest_change_no", nullable = false)
    private long latestChangeNo;

    @Column(name = "reservation_no")
    private @Nullable Long reservationNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "scheduled_status", length = 16)
    private @Nullable TenantStatus scheduledStatus;

    @Column(name = "scheduled_at")
    private @Nullable Instant scheduledAt;

    @Column(name = "is_recheck_needed", nullable = false)
    private boolean recheckNeeded;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    private TenantSnapshot(
            TenantStatus currentStatus,
            long appliedNo,
            Instant appliedAt,
            Instant reflectedAt,
            long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt) {
        this.singletonId = SINGLETON_ID;
        this.currentStatus = Objects.requireNonNull(currentStatus);
        this.appliedNo = appliedNo;
        this.appliedAt = Objects.requireNonNull(appliedAt);
        this.reflectedAt = Objects.requireNonNull(reflectedAt);
        this.latestChangeNo = latestChangeNo;
        this.reservationNo = reservationNo;
        this.scheduledStatus = scheduledStatus;
        this.scheduledAt = scheduledAt;
        this.recheckNeeded = false;
    }

    public static TenantSnapshot create(
            TenantStatus currentStatus,
            long appliedNo,
            Instant appliedAt,
            Instant reflectedAt,
            long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt) {
        return new TenantSnapshot(
                currentStatus,
                appliedNo,
                appliedAt,
                reflectedAt,
                latestChangeNo,
                reservationNo,
                scheduledStatus,
                scheduledAt);
    }

    /** R-RPT-01 운영 종료 적용이 확정되었는지 여부. 예정만으로는 바뀌지 않는다. */
    public boolean isEnded() {
        return this.currentStatus == TenantStatus.ENDED;
    }

    /** F-RPT-08 정리 확인에서 받은 실제 종료 확정 번호 이상으로 종료가 반영되었는지 판정한다. */
    public boolean isEndReflected(long endedAppliedNo) {
        return this.currentStatus == TenantStatus.ENDED && this.appliedNo >= endedAppliedNo;
    }

    /**
     * EV-TNT-02 또는 API-TNT-29 결과를 반영한다.
     * 현재 상태는 {@code applyCurrent}가 참이고 {@code nextAppliedNo > appliedNo}일 때만,
     * 예정은 {@code nextChangeNo > latestChangeNo}일 때만 통째로 교체한다.
     */
    public boolean applyUpdate(
            boolean applyCurrent,
            TenantStatus nextStatus,
            long nextAppliedNo,
            Instant nextAppliedAt,
            long nextChangeNo,
            @Nullable Long nextReservationNo,
            @Nullable TenantStatus nextScheduledStatus,
            @Nullable Instant nextScheduledAt,
            Instant reflectedAt) {
        boolean changed = false;
        if (applyCurrent && nextAppliedNo > this.appliedNo) {
            this.currentStatus = Objects.requireNonNull(nextStatus);
            this.appliedNo = nextAppliedNo;
            this.appliedAt = Objects.requireNonNull(nextAppliedAt);
            this.reflectedAt = Objects.requireNonNull(reflectedAt);
            changed = true;
        }
        if (nextChangeNo > this.latestChangeNo) {
            this.latestChangeNo = nextChangeNo;
            if (nextReservationNo != null && nextScheduledStatus != null && nextScheduledAt != null) {
                this.reservationNo = nextReservationNo;
                this.scheduledStatus = nextScheduledStatus;
                this.scheduledAt = nextScheduledAt;
            } else {
                this.reservationNo = null;
                this.scheduledStatus = null;
                this.scheduledAt = null;
            }
            changed = true;
        }
        return changed;
    }

    public void markRecheckNeeded() {
        this.recheckNeeded = true;
    }

    public void clearRecheckNeeded() {
        this.recheckNeeded = false;
    }
}
