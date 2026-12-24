package com.moduta.report.domain.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReportTest {

    private static final Instant NOW = Instant.parse("2026-12-24T01:00:00Z");

    @Test
    @DisplayName("F-RPT-01 기타 문의와 비이용 중 분실은 생성 즉시 CONFIRMED 상태가 된다")
    void inquiryAndLossNotInUseStartConfirmed() {
        Report inquiry = Report.createInquiry("rpt-1", "req-1", "user-1", "방치된 자전거를 확인해 주세요.", NOW);
        Report loss = Report.createLossNotInUse("rpt-2", "req-2", "user-1", "001-000123", "길가에 방치되어 있습니다.", NOW);

        assertThat(inquiry.getIntakeStatus()).isEqualTo(IntakeStatus.CONFIRMED);
        assertThat(inquiry.getIntakeResolvedAt()).isEqualTo(NOW);
        assertThat(inquiry.isRidingAtReport()).isFalse();

        assertThat(loss.getIntakeStatus()).isEqualTo(IntakeStatus.CONFIRMED);
        assertThat(loss.isLossInUse()).isFalse();
        assertThat(loss.getBikeNo()).isEqualTo("001-000123");
    }

    @Test
    @DisplayName("F-RPT-01 D-RPT-07 고장 신고는 OTHER 세부 유형을 허용하고 잘못된 세부 유형은 거절한다")
    void breakdownSupportsOtherAndRejectsWrongSubType() {
        Report other = Report.createBreakdown(
                "rpt-1", "req-1", "user-1", ReportSubType.OTHER, "001-000123", "안장이 심하게 흔들립니다.", NOW);
        assertThat(other.getSubType()).isEqualTo(ReportSubType.OTHER);
        assertThat(other.getIntakeStatus()).isEqualTo(IntakeStatus.PENDING);

        assertThatThrownBy(() -> Report.createBreakdown(
                        "rpt-2", "req-2", "user-1", ReportSubType.RETURN_ISSUE, "001-000123", "잘못된 세부 유형입니다.", NOW))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ReportErrorCode.RPT_INVALID_INPUT);
    }

    @Test
    @DisplayName("F-RPT-01 E1 신고 내용은 5자 미만이거나 자전거 번호 형식이 틀리면 거절한다")
    void rejectsShortContentAndInvalidBikeNo() {
        assertThatThrownBy(() -> Report.createInquiry("rpt-1", "req-1", "user-1", "짧음", NOW))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ReportErrorCode.RPT_INVALID_INPUT);

        assertThatThrownBy(() -> Report.createLossNotInUse("rpt-2", "req-2", "user-1", "12-345", "자전거 번호가 잘못됨", NOW))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ReportErrorCode.RPT_INVALID_INPUT);

        String id40 = "001-" + "a".repeat(36);
        String id41 = "001-" + "a".repeat(37);
        Report ok = Report.createReturnIssue(
                "rpt-40",
                "req-40",
                "user-1",
                id40,
                null,
                new BigDecimal("37.5665000"),
                new BigDecimal("126.9780000"),
                id40,
                null,
                NOW);
        assertThat(ok.getRentalId()).isEqualTo(id40);

        assertThatThrownBy(() -> Report.createReturnIssue(
                        "rpt-41",
                        "req-41",
                        "user-1",
                        id41,
                        null,
                        new BigDecimal("37.5665000"),
                        new BigDecimal("126.9780000"),
                        null,
                        null,
                        NOW))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ReportErrorCode.RPT_INVALID_INPUT);

        assertThatThrownBy(() -> Report.createUnlockFail(
                        "rpt-42", "req-42", "user-1", UnlockTarget.RENT_REQUEST, null, id41, null, null, null, NOW))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ReportErrorCode.RPT_INVALID_INPUT);
    }

    @Test
    @DisplayName("F-RPT-02·05 D-RPT-05 장기 미처리는 접수 후 정확히 24시간을 초과한 미종결 확정 건만 해당한다")
    void longUnprocessedRequiresStrictlyOver24Hours() {
        Report report = Report.createInquiry("rpt-1", "req-1", "user-1", "문의 내용이 5자 이상입니다.", NOW);

        assertThat(report.isLongUnprocessed(NOW.plusSeconds(24 * 3600L))).isFalse();
        assertThat(report.isLongUnprocessed(NOW.plusSeconds(24 * 3600L + 1))).isTrue();

        report.applyAcceptedDecision(DecisionKind.ANSWERED, "확인 후 답변드립니다.", false, NOW.plusSeconds(3600));
        assertThat(report.isLongUnprocessed(NOW.plusSeconds(25 * 3600L))).isFalse();
    }

    @Test
    @DisplayName("R-RPT-03 신고 유형별로 허용된 처리 결정만 통과한다")
    void checksAllowedDecisionsByReportType() {
        Report usageReturn = Report.createReturnIssue(
                "rpt-1",
                "req-1",
                "user-1",
                "001-rental-1",
                null,
                new BigDecimal("37.5665000"),
                new BigDecimal("126.9780000"),
                null,
                null,
                NOW);
        Report breakdown = Report.createBreakdown(
                "rpt-2", "req-2", "user-1", ReportSubType.BRAKE, "001-000123", "브레이크 고장입니다.", NOW);
        Report inquiry = Report.createInquiry("rpt-3", "req-3", "user-1", "일반 문의 내용입니다.", NOW);

        assertThat(usageReturn.isDecisionAllowed(DecisionKind.CORRECTION)).isTrue();
        assertThat(usageReturn.isDecisionAllowed(DecisionKind.RECOVERY_NEEDED)).isFalse();

        assertThat(breakdown.isDecisionAllowed(DecisionKind.RECOVERY_NEEDED)).isTrue();
        assertThat(breakdown.isDecisionAllowed(DecisionKind.SITE_CHECK)).isFalse();

        assertThat(inquiry.isDecisionAllowed(DecisionKind.ANSWERED)).isTrue();
        assertThat(inquiry.isDecisionAllowed(DecisionKind.RECOVERY_NEEDED)).isFalse();
    }

    @Test
    @DisplayName("F-RPT-03 D-RPT-21 보정 대기 중 거절이 확인되면 접수로 되돌리고, 같은 답변 재저장은 무시한다")
    void revertCorrectionPendingAndIdempotentReply() {
        Report report = Report.createReturnIssue(
                "rpt-1",
                "req-1",
                "user-1",
                "001-rental-1",
                null,
                new BigDecimal("37.5665000"),
                new BigDecimal("126.9780000"),
                null,
                null,
                NOW);
        report.confirmIntake("THEFT_HOLD", "001-000123", true, true, NOW.plusSeconds(1));

        report.markCorrectionPending();
        assertThat(report.getStatus()).isEqualTo(ReportStatus.IN_PROGRESS);
        assertThat(report.getFinalDecision()).isNull();

        report.revertCorrectionPending();
        assertThat(report.getStatus()).isEqualTo(ReportStatus.RECEIVED);

        assertThat(report.updateReply("확인 중입니다.", NOW.plusSeconds(10))).isTrue();
        assertThat(report.getReplySeq()).isEqualTo(1);
        assertThat(report.updateReply("확인 중입니다.", NOW.plusSeconds(20))).isFalse();
        assertThat(report.getReplySeq()).isEqualTo(1);
    }
}
