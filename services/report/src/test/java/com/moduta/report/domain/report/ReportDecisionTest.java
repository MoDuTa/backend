package com.moduta.report.domain.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReportDecisionTest {

    private static final Instant NOW = Instant.parse("2026-12-24T01:00:00Z");

    @Test
    @DisplayName("F-RPT-03 D-RPT-25 반납 보정 결정은 현장 확인 시각을 선택으로 저장할 수 있다")
    void returnCorrectionAllowsOptionalSiteCheckedAt() {
        ReportDecision decision = ReportDecision.createPendingForRental(
                "dec-1",
                "rpt-1",
                DecisionKind.CORRECTION,
                HandlingMethod.RETURN_CORRECTION,
                "001-stn-1",
                null,
                NOW.minusSeconds(600),
                null,
                "현장 확인 후 반납 보정",
                "반납 보정 처리했습니다.",
                "admin-1",
                UserRole.TENANT_MASTER,
                "req-1",
                NOW,
                ReportStatus.RECEIVED);

        assertThat(decision.getStatus()).isEqualTo(DecisionStatus.PENDING);
        assertThat(decision.getSiteCheckedAt()).isEqualTo(NOW.minusSeconds(600));

        decision.accept("FIXED", "{\"fee\":0}", ReportStatus.CLOSED, NOW.plusSeconds(2));
        assertThat(decision.getStatus()).isEqualTo(DecisionStatus.ACCEPTED);
        assertThat(decision.getStatusAfter()).isEqualTo(ReportStatus.CLOSED);
    }

    @Test
    @DisplayName("R-RPT-01·03 중앙 GENERAL은 결정을 만들 수 없고, 답변 완료에는 공개 답변이 필수다")
    void validatesRoleAndRequiredPublicReply() {
        assertThatThrownBy(() -> ReportDecision.createImmediate(
                        "dec-1",
                        "rpt-1",
                        DecisionKind.ANSWERED,
                        null,
                        null,
                        null,
                        "답변입니다.",
                        "central-1",
                        UserRole.CENTRAL_GENERAL,
                        "req-1",
                        NOW,
                        ReportStatus.RECEIVED,
                        ReportStatus.CLOSED))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ReportErrorCode.RPT_FORBIDDEN);

        assertThatThrownBy(() -> ReportDecision.createImmediate(
                        "dec-2",
                        "rpt-1",
                        DecisionKind.ANSWERED,
                        null,
                        null,
                        null,
                        null,
                        "admin-1",
                        UserRole.TENANT_GENERAL,
                        "req-2",
                        NOW,
                        ReportStatus.RECEIVED,
                        ReportStatus.CLOSED))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ReportErrorCode.RPT_INVALID_INPUT);
    }
}
