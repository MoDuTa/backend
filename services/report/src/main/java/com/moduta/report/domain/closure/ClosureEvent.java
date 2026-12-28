package com.moduta.report.domain.closure;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-RPT-02·07 신고를 일괄 종료시키는 종결 사건(closure_event 테이블). */
@Getter
@Entity
@Table(name = "closure_event")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ClosureEvent {

    private static final String BIKE_NO_PATTERN = "^[0-9]{3}-[0-9]{6}$";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "closure_event_id")
    private @Nullable Long closureEventId;

    @Enumerated(EnumType.STRING)
    @Column(name = "cause", length = 20, nullable = false)
    private ClosureCause cause;

    @Column(name = "bike_no", length = 10, nullable = false)
    private String bikeNo;

    @Column(name = "basis_at", nullable = false)
    private Instant basisAt;

    @Column(name = "intake_id", length = 40)
    private @Nullable String intakeId;

    @Column(name = "center_id", length = 40)
    private @Nullable String centerId;

    @Column(name = "change_seq")
    private @Nullable Long changeSeq;

    @Column(name = "source_event_id", nullable = false)
    private UUID sourceEventId;

    @Column(name = "closed_count", nullable = false)
    private int closedCount;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    private ClosureEvent(
            ClosureCause cause,
            String bikeNo,
            Instant basisAt,
            @Nullable String intakeId,
            @Nullable String centerId,
            @Nullable Long changeSeq,
            UUID sourceEventId) {
        if (bikeNo == null || !bikeNo.matches(BIKE_NO_PATTERN)) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        this.cause = Objects.requireNonNull(cause);
        this.bikeNo = bikeNo;
        this.basisAt = Objects.requireNonNull(basisAt);
        this.intakeId = intakeId;
        this.centerId = centerId;
        this.changeSeq = changeSeq;
        this.sourceEventId = Objects.requireNonNull(sourceEventId);
        this.closedCount = 0;
    }

    /** EV-FOP-02 정비센터 입고 완료 종결 사건 생성. */
    public static ClosureEvent forIntakeDone(
            String bikeNo, Instant completedAt, String intakeId, String centerId, UUID sourceEventId) {
        if (intakeId == null || intakeId.isBlank() || centerId == null || centerId.isBlank()) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return new ClosureEvent(ClosureCause.INTAKE_DONE, bikeNo, completedAt, intakeId, centerId, null, sourceEventId);
    }

    /** EV-RNT-04 장기 미회수 Y 종결 사건 생성. */
    public static ClosureEvent forLongUnrecovered(
            String bikeNo, Instant changedAt, long changeSeq, UUID sourceEventId) {
        if (changeSeq < 0) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return new ClosureEvent(ClosureCause.LONG_UNRECOVERED, bikeNo, changedAt, null, null, changeSeq, sourceEventId);
    }

    /** EV-BIK-03 고장 신고 사유 해제 종결 사건 생성. */
    public static ClosureEvent forBreakdownCleared(String bikeNo, Instant submittedAt, UUID sourceEventId) {
        return new ClosureEvent(ClosureCause.BREAKDOWN_CLEARED, bikeNo, submittedAt, null, null, null, sourceEventId);
    }

    public void recordClosedCount(int count) {
        if (count < 0) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        this.closedCount = count;
    }

    /** F-RPT-01·07·09 뒤늦게 접수 확정된 신고가 이 종결 사건의 대상인지 판정한다. */
    public boolean appliesTo(com.moduta.report.domain.report.Report report) {
        if (this.cause == ClosureCause.INTAKE_DONE) {
            return !this.basisAt.isBefore(report.getReceivedAt());
        }
        if (this.cause == ClosureCause.LONG_UNRECOVERED) {
            return this.basisAt.isAfter(report.getReceivedAt());
        }
        return this.cause == ClosureCause.BREAKDOWN_CLEARED
                && report.getReportType() == com.moduta.report.domain.report.ReportType.BREAKDOWN
                && this.basisAt.isAfter(report.getReceivedAt());
    }
}
