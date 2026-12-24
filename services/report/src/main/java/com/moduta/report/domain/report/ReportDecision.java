package com.moduta.report.domain.report;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_FORBIDDEN;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/** F-RPT-02·03 처리 담당자의 처리 결정 한 번과 rental 반영 결과(report_decision 테이블). */
@Getter
@Entity
@Table(name = "report_decision")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReportDecision {

    @Id
    @Column(name = "decision_id", length = 40, nullable = false)
    private String decisionId;

    @Column(name = "report_id", length = 40, nullable = false)
    private String reportId;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision", length = 20, nullable = false)
    private DecisionKind decision;

    @Enumerated(EnumType.STRING)
    @Column(name = "handling_method", length = 20)
    private @Nullable HandlingMethod handlingMethod;

    @Column(name = "return_station_id", length = 40)
    private @Nullable String returnStationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "site_result", length = 12)
    private @Nullable SiteResult siteResult;

    @Column(name = "site_checked_at")
    private @Nullable Instant siteCheckedAt;

    @Column(name = "site_station_id", length = 40)
    private @Nullable String siteStationId;

    @Column(name = "memo", length = 300)
    private @Nullable String memo;

    @Column(name = "public_reply", length = 500)
    private @Nullable String publicReply;

    @Column(name = "actor_id", length = 40, nullable = false)
    private String actorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "actor_role", length = 16, nullable = false)
    private UserRole actorRole;

    @Column(name = "request_id", length = 80, nullable = false)
    private String requestId;

    @Column(name = "decided_at", nullable = false)
    private Instant decidedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 12, nullable = false)
    private DecisionStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "status_before", length = 16, nullable = false)
    private ReportStatus statusBefore;

    @Enumerated(EnumType.STRING)
    @Column(name = "status_after", length = 16)
    private @Nullable ReportStatus statusAfter;

    @Column(name = "rental_result", length = 30)
    private @Nullable String rentalResult;

    @Column(name = "reject_code", length = 60)
    private @Nullable String rejectCode;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "result_detail", columnDefinition = "jsonb")
    private @Nullable String resultDetail;

    @Column(name = "check_count", nullable = false)
    private int checkCount;

    @Column(name = "resolved_at")
    private @Nullable Instant resolvedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    private ReportDecision(
            String decisionId,
            String reportId,
            DecisionKind decision,
            @Nullable HandlingMethod handlingMethod,
            @Nullable String returnStationId,
            @Nullable SiteResult siteResult,
            @Nullable Instant siteCheckedAt,
            @Nullable String siteStationId,
            @Nullable String memo,
            @Nullable String publicReply,
            String actorId,
            UserRole actorRole,
            String requestId,
            Instant decidedAt,
            DecisionStatus status,
            ReportStatus statusBefore,
            @Nullable ReportStatus statusAfter,
            @Nullable Instant resolvedAt) {
        validateActorRole(actorRole);
        validateDecisionFields(
                decision, handlingMethod, returnStationId, siteResult, siteCheckedAt, siteStationId, publicReply);
        this.decisionId = Objects.requireNonNull(decisionId);
        this.reportId = Objects.requireNonNull(reportId);
        this.decision = Objects.requireNonNull(decision);
        this.handlingMethod = handlingMethod;
        this.returnStationId = returnStationId;
        this.siteResult = siteResult;
        this.siteCheckedAt = siteCheckedAt;
        this.siteStationId = siteStationId;
        this.memo = memo;
        this.publicReply = publicReply == null ? null : publicReply.strip();
        this.actorId = Objects.requireNonNull(actorId);
        this.actorRole = actorRole;
        this.requestId = Objects.requireNonNull(requestId);
        this.decidedAt = Objects.requireNonNull(decidedAt);
        this.status = Objects.requireNonNull(status);
        this.statusBefore = Objects.requireNonNull(statusBefore);
        this.statusAfter = statusAfter;
        this.checkCount = 0;
        this.resolvedAt = resolvedAt;
    }

    /** rental을 부르지 않고 즉시 확정되는 결정(회수 필요, 답변 완료, 일반 이상 없음, 바꿀 것 없는 현장 확인). */
    public static ReportDecision createImmediate(
            String decisionId,
            String reportId,
            DecisionKind decision,
            @Nullable SiteResult siteResult,
            @Nullable Instant siteCheckedAt,
            @Nullable String memo,
            @Nullable String publicReply,
            String actorId,
            UserRole actorRole,
            String requestId,
            Instant decidedAt,
            ReportStatus statusBefore,
            ReportStatus statusAfter) {
        if (decision == DecisionKind.CORRECTION || (siteResult != null && siteResult != SiteResult.NO_CHANGE)) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return new ReportDecision(
                decisionId,
                reportId,
                decision,
                null,
                null,
                siteResult,
                siteCheckedAt,
                null,
                memo,
                publicReply,
                actorId,
                actorRole,
                requestId,
                decidedAt,
                DecisionStatus.ACCEPTED,
                statusBefore,
                Objects.requireNonNull(statusAfter),
                decidedAt);
    }

    /** rental 호출이 필요한 결정(이용·반납 보정 연계, 이용·반납 이상 없음 CLOSE_ONLY, 현장 확인 미발견·위치 정정). */
    public static ReportDecision createPendingForRental(
            String decisionId,
            String reportId,
            DecisionKind decision,
            @Nullable HandlingMethod handlingMethod,
            @Nullable String returnStationId,
            @Nullable SiteResult siteResult,
            @Nullable Instant siteCheckedAt,
            @Nullable String siteStationId,
            @Nullable String memo,
            @Nullable String publicReply,
            String actorId,
            UserRole actorRole,
            String requestId,
            Instant decidedAt,
            ReportStatus statusBefore) {
        boolean callsRental =
                handlingMethod != null || siteResult == SiteResult.NOT_FOUND || siteResult == SiteResult.RELOCATED;
        if (!callsRental) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return new ReportDecision(
                decisionId,
                reportId,
                decision,
                handlingMethod,
                returnStationId,
                siteResult,
                siteCheckedAt,
                siteStationId,
                memo,
                publicReply,
                actorId,
                actorRole,
                requestId,
                decidedAt,
                DecisionStatus.PENDING,
                statusBefore,
                null,
                null);
    }

    /** rental 수락 결과를 반영한다. */
    public void accept(
            String rentalResult, @Nullable String resultDetail, ReportStatus statusAfter, Instant resolvedAt) {
        if (this.status != DecisionStatus.PENDING) {
            return;
        }
        this.status = DecisionStatus.ACCEPTED;
        this.rentalResult = Objects.requireNonNull(rentalResult);
        this.resultDetail = resultDetail;
        this.statusAfter = Objects.requireNonNull(statusAfter);
        this.resolvedAt = Objects.requireNonNull(resolvedAt);
    }

    /** rental 명시적 거절 결과를 반영한다. */
    public void reject(String rejectCode, @Nullable String resultDetail, Instant resolvedAt) {
        if (this.status != DecisionStatus.PENDING) {
            return;
        }
        if (rejectCode == null || rejectCode.isBlank()) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        this.status = DecisionStatus.REJECTED;
        this.rejectCode = rejectCode;
        this.resultDetail = resultDetail;
        this.resolvedAt = Objects.requireNonNull(resolvedAt);
    }

    public void incrementCheckCount() {
        this.checkCount++;
    }

    private static void validateActorRole(UserRole role) {
        if (role != UserRole.TENANT_MASTER && role != UserRole.TENANT_GENERAL && role != UserRole.CENTRAL_MASTER) {
            throw new BusinessException(RPT_FORBIDDEN);
        }
    }

    private static void validateDecisionFields(
            DecisionKind decision,
            @Nullable HandlingMethod handlingMethod,
            @Nullable String returnStationId,
            @Nullable SiteResult siteResult,
            @Nullable Instant siteCheckedAt,
            @Nullable String siteStationId,
            @Nullable String publicReply) {
        if (decision == DecisionKind.CORRECTION) {
            if (handlingMethod == null || handlingMethod == HandlingMethod.CLOSE_ONLY) {
                throw new BusinessException(RPT_INVALID_INPUT);
            }
        } else if (handlingMethod != null) {
            if (decision != DecisionKind.NO_ISSUE || handlingMethod != HandlingMethod.CLOSE_ONLY) {
                throw new BusinessException(RPT_INVALID_INPUT);
            }
        }
        boolean needsReturnStation = handlingMethod == HandlingMethod.RETURN_CORRECTION;
        if (needsReturnStation != (returnStationId != null && !returnStationId.isBlank())) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }

        if ((decision == DecisionKind.SITE_CHECK) != (siteResult != null)) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        if (siteResult != null && siteResult != SiteResult.NO_CHANGE && siteCheckedAt == null) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        // D-RPT-25: 반납 보정 결정에도 현장 확인 시각을 선택으로 저장할 수 있다.
        if (siteCheckedAt != null && siteResult == null && handlingMethod != HandlingMethod.RETURN_CORRECTION) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        if ((siteResult == SiteResult.RELOCATED) != (siteStationId != null && !siteStationId.isBlank())) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }

        if ((decision == DecisionKind.ANSWERED || decision == DecisionKind.NO_ISSUE)
                && (publicReply == null || publicReply.isBlank())) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        if (publicReply != null && publicReply.isBlank()) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
    }
}
