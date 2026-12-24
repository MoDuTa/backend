package com.moduta.report.domain.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.report.domain.closure.ClosureEvent;
import com.moduta.report.domain.closure.ClosureEventRepository;
import com.moduta.report.domain.closure.UnrecoveredChange;
import com.moduta.report.domain.closure.UnrecoveredChangeRepository;
import com.moduta.report.domain.copy.TenantSnapshot;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

@IntegrationTest
@SpringBootTest
class ReportDomainRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-12-24T01:00:00Z");

    @Autowired
    ReportRepository reportRepository;

    @Autowired
    ReportDecisionRepository decisionRepository;

    @Autowired
    ReportReplyRepository replyRepository;

    @Autowired
    ReportNoticeRepository noticeRepository;

    @Autowired
    UnrecoveredChangeRepository unrecoveredChangeRepository;

    @Autowired
    ClosureEventRepository closureEventRepository;

    @Autowired
    TenantSnapshotRepository tenantSnapshotRepository;

    @Test
    @DisplayName("ERD 3장 7개 업무 테이블 엔티티와 Flyway 제약(D-RPT-07·D-RPT-25 포함)이 모두 정상 저장·조회된다")
    void savesAndLoadsAllReportDomainEntities() {
        Report breakdown = Report.createBreakdown(
                "0193d4e7-1da0-7fa4-a501-000000000001",
                "req-key-1",
                "user-1",
                ReportSubType.OTHER,
                "001-000123",
                "안장 고정 장치가 헐겁습니다.",
                NOW);
        breakdown.confirmIntake("INSPECTION_REQUESTED", "001-000123", false, false, NOW.plusSeconds(1));
        reportRepository.saveAndFlush(breakdown);

        Report returnIssue = Report.createReturnIssue(
                "0193d4e7-1da0-7fa4-a501-000000000002",
                "req-key-2",
                "user-1",
                "001-rental-001",
                "반납 잠금을 걸었는데 종료가 안 됩니다.",
                new BigDecimal("37.5665000"),
                new BigDecimal("126.9780000"),
                "001-stn-001",
                "{\"beacon\":\"ok\"}",
                NOW);
        returnIssue.confirmIntake("THEFT_HOLD", "001-000123", true, true, NOW.plusSeconds(1));
        reportRepository.saveAndFlush(returnIssue);

        ReportDecision decision = ReportDecision.createPendingForRental(
                "0193d4e7-1da0-7fa4-a501-000000000101",
                returnIssue.getReportId(),
                DecisionKind.CORRECTION,
                HandlingMethod.RETURN_CORRECTION,
                "001-stn-001",
                null,
                NOW.plusSeconds(30),
                null,
                "현장 확인 완료",
                "반납 보정이 완료되었습니다.",
                "admin-1",
                UserRole.TENANT_MASTER,
                "trace-1",
                NOW.plusSeconds(60),
                ReportStatus.RECEIVED);
        decisionRepository.saveAndFlush(decision);

        ReportReply reply = ReportReply.create(
                returnIssue.getReportId(),
                1,
                "반납 보정이 완료되었습니다.",
                decision.getDecisionId(),
                "admin-1",
                UserRole.TENANT_MASTER,
                "trace-1",
                ReportStatus.RECEIVED,
                NOW.plusSeconds(60),
                UUID.randomUUID());
        replyRepository.saveAndFlush(reply);

        ReportNotice notice = ReportNotice.forNewReport(breakdown.getReportId(), NOW.plusSeconds(1), UUID.randomUUID());
        noticeRepository.saveAndFlush(notice);

        UnrecoveredChange unrecoveredChange = UnrecoveredChange.create("001-000123", 1L, true, NOW.plusSeconds(120));
        unrecoveredChangeRepository.saveAndFlush(unrecoveredChange);

        ClosureEvent closureEvent =
                ClosureEvent.forLongUnrecovered("001-000123", NOW.plusSeconds(120), 1L, UUID.randomUUID());
        closureEventRepository.saveAndFlush(closureEvent);

        TenantSnapshot snapshot = TenantSnapshot.create(TenantStatus.ACTIVE, 1L, NOW, NOW, 1L, null, null, null);
        tenantSnapshotRepository.saveAndFlush(snapshot);

        assertThat(reportRepository.findByReporterIdAndRequestKey("user-1", "req-key-1"))
                .isPresent();
        assertThat(decisionRepository.findByReportIdAndStatus(returnIssue.getReportId(), DecisionStatus.PENDING))
                .isPresent();
        assertThat(replyRepository.findByIdReportIdOrderByIdReplySeqAsc(returnIssue.getReportId()))
                .hasSize(1);
        assertThat(closureEvent.getClosureEventId()).isNotNull();
        assertThat(tenantSnapshotRepository.findSingleton()).isPresent();
    }

    @Test
    @DisplayName("F-RPT-01 uq_report_request 같은 신고자와 같은 요청 고유값은 중복 저장할 수 없다")
    void rejectsDuplicateRequestKey() {
        Report first = Report.createInquiry("rpt-dup-1", "same-key", "user-1", "첫 번째 문의입니다.", NOW);
        Report second = Report.createInquiry("rpt-dup-2", "same-key", "user-1", "두 번째 문의입니다.", NOW);
        reportRepository.saveAndFlush(first);

        assertThatThrownBy(() -> reportRepository.saveAndFlush(second))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
