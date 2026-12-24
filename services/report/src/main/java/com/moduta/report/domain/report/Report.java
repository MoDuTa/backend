package com.moduta.report.domain.report;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_DECISION_NOT_ALLOWED;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_VERSION_CONFLICT;

import com.moduta.common.core.error.BusinessException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/** F-RPT-01~07·09 시민이 등록한 신고 한 건(report 테이블). */
@Getter
@Entity
@Table(name = "report")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Report {

    public static final Duration LONG_UNPROCESSED_THRESHOLD = Duration.ofHours(24);
    private static final int CONTENT_MIN_LENGTH = 5;
    private static final int CONTENT_MAX_LENGTH = 500;
    private static final int TARGET_ID_MAX_LENGTH = 40;
    private static final String BIKE_NO_PATTERN = "^[0-9]{3}-[0-9]{6}$";

    @Id
    @Column(name = "report_id", length = 40, nullable = false)
    private String reportId;

    @Column(name = "request_key", length = 80, nullable = false)
    private String requestKey;

    @Column(name = "reporter_id", length = 40, nullable = false)
    private String reporterId;

    @Enumerated(EnumType.STRING)
    @Column(name = "report_type", length = 16, nullable = false)
    private ReportType reportType;

    @Enumerated(EnumType.STRING)
    @Column(name = "sub_type", length = 16)
    private @Nullable ReportSubType subType;

    @Column(name = "is_riding_at_report", nullable = false)
    private boolean ridingAtReport;

    @Column(name = "is_loss_in_use", nullable = false)
    private boolean lossInUse;

    @Column(name = "bike_no", length = 10)
    private @Nullable String bikeNo;

    @Column(name = "rental_id", length = 40)
    private @Nullable String rentalId;

    @Column(name = "rent_request_id", length = 40)
    private @Nullable String rentRequestId;

    @Enumerated(EnumType.STRING)
    @Column(name = "unlock_target", length = 16)
    private @Nullable UnlockTarget unlockTarget;

    @Column(name = "content", length = 500)
    private @Nullable String content;

    @Column(name = "location_lat", precision = 10, scale = 7)
    private @Nullable BigDecimal locationLat;

    @Column(name = "location_lng", precision = 10, scale = 7)
    private @Nullable BigDecimal locationLng;

    @Column(name = "locked_station_id", length = 40)
    private @Nullable String lockedStationId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "session_end_evidence", columnDefinition = "jsonb")
    private @Nullable String sessionEndEvidence;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 16, nullable = false)
    private ReportStatus status;

    @Column(name = "version", nullable = false)
    private long version;

    @Enumerated(EnumType.STRING)
    @Column(name = "intake_status", length = 12, nullable = false)
    private IntakeStatus intakeStatus;

    @Column(name = "intake_result", length = 30)
    private @Nullable String intakeResult;

    @Column(name = "intake_reject_code", length = 60)
    private @Nullable String intakeRejectCode;

    @Column(name = "is_pending_guided", nullable = false)
    private boolean pendingGuided;

    @Column(name = "intake_resolved_at")
    private @Nullable Instant intakeResolvedAt;

    @Column(name = "is_theft_hold", nullable = false)
    private boolean theftHold;

    @Column(name = "hold_released_at")
    private @Nullable Instant holdReleasedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "final_decision", length = 20)
    private @Nullable DecisionKind finalDecision;

    @Column(name = "public_reply", length = 500)
    private @Nullable String publicReply;

    @Column(name = "replied_at")
    private @Nullable Instant repliedAt;

    @Column(name = "reply_seq", nullable = false)
    private int replySeq;

    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason", length = 20)
    private @Nullable CloseReason closeReason;

    @Column(name = "closed_at")
    private @Nullable Instant closedAt;

    @Column(name = "closure_event_id")
    private @Nullable Long closureEventId;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    private Report(
            String reportId,
            String requestKey,
            String reporterId,
            ReportType reportType,
            @Nullable ReportSubType subType,
            boolean ridingAtReport,
            boolean lossInUse,
            @Nullable String bikeNo,
            @Nullable String rentalId,
            @Nullable String rentRequestId,
            @Nullable UnlockTarget unlockTarget,
            @Nullable String content,
            @Nullable BigDecimal locationLat,
            @Nullable BigDecimal locationLng,
            @Nullable String lockedStationId,
            @Nullable String sessionEndEvidence,
            Instant receivedAt,
            IntakeStatus intakeStatus,
            @Nullable Instant intakeResolvedAt) {
        this.reportId = Objects.requireNonNull(reportId);
        this.requestKey = Objects.requireNonNull(requestKey);
        this.reporterId = Objects.requireNonNull(reporterId);
        this.reportType = Objects.requireNonNull(reportType);
        this.subType = subType;
        this.ridingAtReport = ridingAtReport;
        this.lossInUse = lossInUse;
        this.bikeNo = bikeNo;
        this.rentalId = rentalId;
        this.rentRequestId = rentRequestId;
        this.unlockTarget = unlockTarget;
        this.content = content;
        this.locationLat = normalizeCoordinate(locationLat);
        this.locationLng = normalizeCoordinate(locationLng);
        this.lockedStationId = lockedStationId;
        this.sessionEndEvidence = sessionEndEvidence;
        this.receivedAt = Objects.requireNonNull(receivedAt).truncatedTo(ChronoUnit.MICROS);
        this.status = ReportStatus.RECEIVED;
        this.version = 1L;
        this.intakeStatus = Objects.requireNonNull(intakeStatus);
        this.intakeResolvedAt = intakeResolvedAt == null ? null : intakeResolvedAt.truncatedTo(ChronoUnit.MICROS);
        this.replySeq = 0;
    }

    /** F-RPT-01 반납 문제 발생(반납 확인 실패) 접수 생성(rental 반영 대기 PENDING). */
    public static Report createReturnIssue(
            String reportId,
            String requestKey,
            String reporterId,
            String rentalId,
            @Nullable String content,
            BigDecimal locationLat,
            BigDecimal locationLng,
            @Nullable String lockedStationId,
            @Nullable String sessionEndEvidence,
            Instant receivedAt) {
        validateOptionalContent(content);
        validateCoordinates(locationLat, locationLng);
        return new Report(
                reportId,
                requestKey,
                reporterId,
                ReportType.USAGE_RETURN,
                ReportSubType.RETURN_ISSUE,
                false,
                false,
                null,
                requireTargetId(rentalId),
                null,
                null,
                normalizeOptionalContent(content),
                locationLat,
                locationLng,
                normalizeOptionalTargetId(lockedStationId),
                sessionEndEvidence,
                receivedAt,
                IntakeStatus.PENDING,
                null);
    }

    /** F-RPT-01 잠금 해제 실패 접수 생성(rental 반영 대기 PENDING). */
    public static Report createUnlockFail(
            String reportId,
            String requestKey,
            String reporterId,
            UnlockTarget unlockTarget,
            @Nullable String rentalId,
            @Nullable String rentRequestId,
            @Nullable String content,
            @Nullable BigDecimal locationLat,
            @Nullable BigDecimal locationLng,
            Instant receivedAt) {
        validateOptionalContent(content);
        if ((locationLat == null) != (locationLng == null)) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        if (locationLat != null && locationLng != null) {
            validateCoordinates(locationLat, locationLng);
        }
        String normalizedRentalId = null;
        String normalizedRentRequestId = null;
        if (unlockTarget == UnlockTarget.RENT_REQUEST) {
            if (isBlank(rentRequestId) || rentalId != null) {
                throw new BusinessException(RPT_INVALID_INPUT);
            }
            normalizedRentRequestId = requireTargetId(rentRequestId);
        } else if (unlockTarget == UnlockTarget.TEMP_LOCK) {
            if (isBlank(rentalId) || rentRequestId != null) {
                throw new BusinessException(RPT_INVALID_INPUT);
            }
            normalizedRentalId = requireTargetId(rentalId);
        } else {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return new Report(
                reportId,
                requestKey,
                reporterId,
                ReportType.USAGE_RETURN,
                ReportSubType.UNLOCK_FAIL,
                false,
                false,
                null,
                normalizedRentalId,
                normalizedRentRequestId,
                unlockTarget,
                normalizeOptionalContent(content),
                locationLat,
                locationLng,
                null,
                null,
                receivedAt,
                IntakeStatus.PENDING,
                null);
    }

    /** F-RPT-01 고장 신고 접수 생성(rental 반영 대기 PENDING). */
    public static Report createBreakdown(
            String reportId,
            String requestKey,
            String reporterId,
            ReportSubType subType,
            String bikeNo,
            String content,
            Instant receivedAt) {
        if (!subType.belongsTo(ReportType.BREAKDOWN)) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        validateBikeNo(bikeNo);
        String normalizedContent = validateRequiredContent(content);
        return new Report(
                reportId,
                requestKey,
                reporterId,
                ReportType.BREAKDOWN,
                subType,
                false,
                false,
                bikeNo,
                null,
                null,
                null,
                normalizedContent,
                null,
                null,
                null,
                null,
                receivedAt,
                IntakeStatus.PENDING,
                null);
    }

    /** F-RPT-01 이용 중 분실 신고 접수 생성(rental 반영 대기 PENDING). */
    public static Report createLossInUse(
            String reportId,
            String requestKey,
            String reporterId,
            String rentalId,
            String content,
            Instant receivedAt) {
        String normalizedContent = validateRequiredContent(content);
        return new Report(
                reportId,
                requestKey,
                reporterId,
                ReportType.LOSS,
                null,
                true,
                true,
                null,
                requireTargetId(rentalId),
                null,
                null,
                normalizedContent,
                null,
                null,
                null,
                null,
                receivedAt,
                IntakeStatus.PENDING,
                null);
    }

    /** F-RPT-01 비이용 중 분실 제보 접수 생성(rental 호출 없이 즉시 CONFIRMED). */
    public static Report createLossNotInUse(
            String reportId, String requestKey, String reporterId, String bikeNo, String content, Instant receivedAt) {
        validateBikeNo(bikeNo);
        String normalizedContent = validateRequiredContent(content);
        return new Report(
                reportId,
                requestKey,
                reporterId,
                ReportType.LOSS,
                null,
                false,
                false,
                bikeNo,
                null,
                null,
                null,
                normalizedContent,
                null,
                null,
                null,
                null,
                receivedAt,
                IntakeStatus.CONFIRMED,
                receivedAt);
    }

    /** F-RPT-01 기타 문의 접수 생성(rental 호출 없이 즉시 CONFIRMED). */
    public static Report createInquiry(
            String reportId, String requestKey, String reporterId, String content, Instant receivedAt) {
        String normalizedContent = validateRequiredContent(content);
        return new Report(
                reportId,
                requestKey,
                reporterId,
                ReportType.INQUIRY,
                null,
                false,
                false,
                null,
                null,
                null,
                null,
                normalizedContent,
                null,
                null,
                null,
                null,
                receivedAt,
                IntakeStatus.CONFIRMED,
                receivedAt);
    }

    /** F-RPT-01 rental 접수 반영 확정. */
    public void confirmIntake(
            @Nullable String intakeResult,
            @Nullable String resolvedBikeNo,
            boolean ridingAtReport,
            boolean theftHold,
            Instant resolvedAt) {
        if (this.intakeStatus != IntakeStatus.PENDING) {
            return;
        }
        if (resolvedBikeNo != null) {
            validateBikeNo(resolvedBikeNo);
            this.bikeNo = resolvedBikeNo;
        }
        if (this.reportType == ReportType.USAGE_RETURN) {
            this.ridingAtReport = ridingAtReport;
            this.theftHold = theftHold;
        } else {
            this.theftHold = false;
        }
        this.intakeStatus = IntakeStatus.CONFIRMED;
        this.intakeResult = intakeResult;
        this.intakeResolvedAt = Objects.requireNonNull(resolvedAt);
    }

    /** F-RPT-01 E4 rental 접수 반영 거절로 신고 닫기. */
    public void rejectIntake(String rejectCode, CloseReason closeReason, Instant resolvedAt) {
        if (this.intakeStatus != IntakeStatus.PENDING) {
            return;
        }
        if (closeReason != CloseReason.UNREGISTERED_BIKE && closeReason != CloseReason.INTAKE_REJECTED) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        if (closeReason == CloseReason.UNREGISTERED_BIKE && this.reportType != ReportType.BREAKDOWN) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        this.intakeStatus = IntakeStatus.REJECTED;
        this.intakeRejectCode = requireNonBlank(rejectCode);
        this.intakeResolvedAt = Objects.requireNonNull(resolvedAt);
        this.status = ReportStatus.CLOSED;
        this.closeReason = closeReason;
        this.closedAt = resolvedAt;
    }

    /** F-RPT-01 E4 시민에게 202 '처리 중' 안내를 완료했음을 기록한다. */
    public void markPendingGuided() {
        this.pendingGuided = true;
    }

    /** F-RPT-02·05 장기 미처리 여부. 미종결·확정 건이면서 접수 후 정확히 24시간을 초과해야 한다(D-RPT-05). */
    public boolean isLongUnprocessed(Instant now) {
        return this.intakeStatus == IntakeStatus.CONFIRMED
                && this.status.isOpen()
                && now.isAfter(this.receivedAt.plus(LONG_UNPROCESSED_THRESHOLD));
    }

    /** R-RPT-03 신고 유형별로 허용되는 처리 결정인지 확인한다. */
    public boolean isDecisionAllowed(DecisionKind decision) {
        return switch (this.reportType) {
            case USAGE_RETURN -> decision == DecisionKind.CORRECTION || decision == DecisionKind.NO_ISSUE;
            case BREAKDOWN -> decision == DecisionKind.RECOVERY_NEEDED || decision == DecisionKind.NO_ISSUE;
            case LOSS ->
                decision == DecisionKind.RECOVERY_NEEDED
                        || decision == DecisionKind.SITE_CHECK
                        || decision == DecisionKind.NO_ISSUE;
            case INQUIRY -> decision == DecisionKind.ANSWERED || decision == DecisionKind.NO_ISSUE;
        };
    }

    /** F-RPT-03 버전 검증. */
    public void verifyVersion(long expectedVersion) {
        if (this.version != expectedVersion) {
            throw new BusinessException(RPT_VERSION_CONFLICT);
        }
    }

    /** F-RPT-03 보정 연계 요청 시 rental 응답 대기 상태(처리 중, finalDecision null)로 전환한다. */
    public void markCorrectionPending() {
        if (this.reportType != ReportType.USAGE_RETURN || this.status != ReportStatus.RECEIVED) {
            throw new BusinessException(RPT_DECISION_NOT_ALLOWED);
        }
        this.status = ReportStatus.IN_PROGRESS;
        this.version++;
    }

    /** F-RPT-03·09 보정 대기 중 rental 명시적 거절이 확인되면 접수로 되돌린다(D-RPT-21). */
    public void revertCorrectionPending() {
        if (this.status == ReportStatus.IN_PROGRESS && this.finalDecision == null) {
            this.status = ReportStatus.RECEIVED;
            this.version++;
        }
    }

    /** F-RPT-03 수락된 처리 결정을 신고 원장에 반영한다. */
    public void applyAcceptedDecision(
            DecisionKind decision, @Nullable String replyText, boolean releaseTheftHold, Instant decidedAt) {
        if (!isDecisionAllowed(decision)) {
            throw new BusinessException(RPT_DECISION_NOT_ALLOWED);
        }
        this.finalDecision = decision;
        if (decision == DecisionKind.RECOVERY_NEEDED) {
            this.status = ReportStatus.IN_PROGRESS;
        } else {
            this.status = ReportStatus.CLOSED;
            this.closeReason = CloseReason.ADMIN;
            this.closedAt = Objects.requireNonNull(decidedAt);
        }
        if (releaseTheftHold && this.theftHold && this.holdReleasedAt == null) {
            this.holdReleasedAt = decidedAt;
        }
        if (replyText != null) {
            String trimmed = replyText.strip();
            if (!trimmed.isEmpty() && !trimmed.equals(this.publicReply)) {
                this.publicReply = trimmed;
                this.repliedAt = decidedAt;
                this.replySeq++;
            }
        }
        this.version++;
    }

    /** F-RPT-03 답변만 새로 쓰거나 수정한다. 내용이 같으면 변경하지 않고 false를 반환한다. */
    public boolean updateReply(String replyText, Instant repliedAt) {
        String trimmed = requireNonBlank(replyText);
        if (trimmed.equals(this.publicReply)) {
            return false;
        }
        this.publicReply = trimmed;
        this.repliedAt = Objects.requireNonNull(repliedAt);
        this.replySeq++;
        this.version++;
        return true;
    }

    /** F-RPT-07 종결 사건(입고·장기 미회수·고장 사유 해제)으로 일괄 종료한다. */
    public void closeByEvent(CloseReason reason, long closureEventId, Instant basisAt) {
        if (this.status == ReportStatus.CLOSED) {
            return;
        }
        this.status = ReportStatus.CLOSED;
        this.closeReason = Objects.requireNonNull(reason);
        this.closureEventId = closureEventId;
        this.closedAt = Objects.requireNonNull(basisAt);
        this.version++;
    }

    private static void validateBikeNo(String bikeNo) {
        if (bikeNo == null || !bikeNo.matches(BIKE_NO_PATTERN)) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
    }

    private static String validateRequiredContent(String content) {
        if (content == null) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        String trimmed = content.strip();
        if (trimmed.length() < CONTENT_MIN_LENGTH || trimmed.length() > CONTENT_MAX_LENGTH) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return trimmed;
    }

    private static void validateOptionalContent(@Nullable String content) {
        if (content == null) {
            return;
        }
        String trimmed = content.strip();
        if (trimmed.length() < CONTENT_MIN_LENGTH || trimmed.length() > CONTENT_MAX_LENGTH) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
    }

    private static @Nullable String normalizeOptionalContent(@Nullable String content) {
        return content == null ? null : content.strip();
    }

    private static @Nullable BigDecimal normalizeCoordinate(@Nullable BigDecimal value) {
        return value == null ? null : value.setScale(7, RoundingMode.HALF_UP);
    }

    private static void validateCoordinates(BigDecimal lat, BigDecimal lng) {
        if (lat.abs().compareTo(BigDecimal.valueOf(90)) > 0 || lng.abs().compareTo(BigDecimal.valueOf(180)) > 0) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
    }

    private static String requireTargetId(@Nullable String value) {
        String trimmed = requireNonBlank(value);
        if (trimmed.length() > TARGET_ID_MAX_LENGTH) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return trimmed;
    }

    private static @Nullable String normalizeOptionalTargetId(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.isEmpty() || trimmed.length() > TARGET_ID_MAX_LENGTH) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return trimmed;
    }

    private static String requireNonBlank(@Nullable String value) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return value.strip();
    }

    private static boolean isBlank(@Nullable String value) {
        return value == null || value.isBlank();
    }
}
