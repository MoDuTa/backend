package com.moduta.report.application.port;

import com.moduta.report.domain.report.HandlingMethod;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.SiteResult;
import com.moduta.report.domain.report.UnlockTarget;
import java.math.BigDecimal;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** F-RPT-01·03 지역 rental 내부 신고 반영·처리 호출 포트(API-RNT-28·29·30·31·32·33). */
public interface RentalPort {

    RentalIntakeOutcome reportUnlockFailure(
            String reportId,
            String reporterId,
            Instant reportedAt,
            UnlockTarget unlockTarget,
            @Nullable String rentRequestId,
            @Nullable String rentalId,
            @Nullable String content,
            @Nullable BigDecimal latitude,
            @Nullable BigDecimal longitude);

    RentalIntakeOutcome reportReturnFailure(
            String reportId,
            String reporterId,
            Instant reportedAt,
            String rentalId,
            BigDecimal latitude,
            BigDecimal longitude,
            @Nullable String lockedStationId,
            @Nullable String sessionEndEvidence,
            @Nullable String content);

    RentalIntakeOutcome reportTheft(String reportId, String rentalId, String reporterId, Instant reportedAt);

    RentalIntakeOutcome reportBreakdown(String bikeNo, String reportId, ReportSubType faultType, Instant reportedAt);

    RentalDecisionOutcome resolveUserReport(
            String reportId,
            String decisionId,
            HandlingMethod handlingMethod,
            @Nullable String returnStationId,
            @Nullable Instant checkedAt,
            String handlerId);

    RentalDecisionOutcome submitSiteCheck(
            String bikeNo,
            String reportId,
            String decisionId,
            SiteResult siteResult,
            Instant checkedAt,
            @Nullable String stationId);

    enum Kind {
        CONFIRMED,
        REJECTED,
        UNAVAILABLE
    }

    enum DecisionOutcomeKind {
        ACCEPTED,
        REJECTED,
        UNAVAILABLE
    }

    record RentalIntakeOutcome(
            Kind kind,
            @Nullable String result,
            @Nullable String rejectCode,
            @Nullable String bikeNo,
            boolean theftHold,
            boolean ridingAtReport) {

        public static RentalIntakeOutcome confirmed(
                String result, @Nullable String bikeNo, boolean theftHold, boolean ridingAtReport) {
            return new RentalIntakeOutcome(Kind.CONFIRMED, result, null, bikeNo, theftHold, ridingAtReport);
        }

        public static RentalIntakeOutcome rejected(
                @Nullable String result, String rejectCode, @Nullable String bikeNo) {
            return new RentalIntakeOutcome(Kind.REJECTED, result, rejectCode, bikeNo, false, false);
        }

        public static RentalIntakeOutcome unavailable() {
            return new RentalIntakeOutcome(Kind.UNAVAILABLE, null, null, null, false, false);
        }
    }

    record RentalDecisionOutcome(
            DecisionOutcomeKind kind,
            @Nullable String rentalResult,
            @Nullable String rejectCode,
            @Nullable String resultDetail) {

        public static RentalDecisionOutcome accepted(String rentalResult, @Nullable String resultDetail) {
            return new RentalDecisionOutcome(DecisionOutcomeKind.ACCEPTED, rentalResult, null, resultDetail);
        }

        public static RentalDecisionOutcome rejected(
                @Nullable String rentalResult, String rejectCode, @Nullable String resultDetail) {
            return new RentalDecisionOutcome(DecisionOutcomeKind.REJECTED, rentalResult, rejectCode, resultDetail);
        }

        public static RentalDecisionOutcome unavailable() {
            return new RentalDecisionOutcome(DecisionOutcomeKind.UNAVAILABLE, null, null, null);
        }
    }
}
