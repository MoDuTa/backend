package com.moduta.report.application.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.report.application.port.RentalPort;
import com.moduta.report.application.port.RentalPort.RentalDecisionOutcome;
import com.moduta.report.application.port.RentalPort.RentalIntakeOutcome;
import com.moduta.report.domain.copy.TenantSnapshot;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.DecisionStatus;
import com.moduta.report.domain.report.HandlingMethod;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportDecision;
import com.moduta.report.domain.report.ReportDecisionRepository;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportSubType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
class TheftHoldRealertIntegrationTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-24T06:00:00Z");
    private static final String CITIZEN_1 = "0193d4e7-1da0-7fa4-a501-000000000011";
    private static final String ADMIN_1 = "0193d4e7-1da0-7fa4-a501-000000000101";

    @Autowired
    SendTheftHoldRealerts sendTheftHoldRealerts;

    @Autowired
    RecheckPendingIntakes recheckPendingIntakes;

    @Autowired
    RecheckPendingDecisions recheckPendingDecisions;

    @Autowired
    ReportRepository reportRepository;

    @Autowired
    ReportDecisionRepository decisionRepository;

    @Autowired
    TenantSnapshotRepository tenantSnapshotRepository;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @MockitoBean
    Clock clock;

    @MockitoBean
    RentalPort rentalPort;

    @BeforeEach
    void fixClock() {
        when(clock.instant()).thenReturn(FIXED_NOW);
    }

    private Report saveTheftHoldReport(String id, String rentalId, Instant receivedAt) {
        Report r = Report.createReturnIssue(
                id,
                "key-" + id,
                CITIZEN_1,
                rentalId,
                "반납이 안 됩니다.",
                new BigDecimal("37.5665"),
                new BigDecimal("126.978"),
                "001-st-1",
                null,
                receivedAt);
        r.confirmIntake("THEFT_HOLD", "001-000101", true, true, receivedAt);
        return reportRepository.saveAndFlush(r);
    }

    @Test
    @DisplayName("F-RPT-09 도난 보류 재알림은 24시간 초과 건만 1회 EV-RPT-03(개인정보 제외)을 발행하고, 종료 후에는 CENTRAL_ONLY로 보낸다")
    void sendsTheftHoldRealertOnceAndSwitchesScopeWhenEnded() throws Exception {
        // 1) 24시간 1초 경과 (대상 O)
        saveTheftHoldReport(
                "rpt-hold-over",
                "001-r-over",
                FIXED_NOW.minus(Duration.ofHours(24)).minusSeconds(1));
        // 2) 정확히 24시간 경과 (대상 X)
        saveTheftHoldReport("rpt-hold-exact", "001-r-exact", FIXED_NOW.minus(Duration.ofHours(24)));

        // 2 pod 동시 실행 → 정확히 1건만 발송
        List<Integer> counts = ConcurrentCalls.twice(() -> sendTheftHoldRealerts.execute()).stream()
                .map(ConcurrentCalls.Outcome::value)
                .toList();
        assertThat(counts).containsExactlyInAnyOrder(1, 0);

        String payloadText = jdbc.sql("SELECT payload::text FROM outbox_event WHERE event_type = 'EV-RPT-03'")
                .query(String.class)
                .single();
        JsonNode payload = json.readTree(payloadText);
        assertThat(payload.path("alertType").asString()).isEqualTo("RPT_THEFT_HOLD_REALERT");
        assertThat(payload.path("params").path("realertScope").asString()).isEqualTo("TENANT_AND_CENTRAL");
        assertThat(payload.path("targetRoles")).hasSize(3);
        assertThat(payload.toString()).doesNotContain(CITIZEN_1).doesNotContain("001-000101");

        // 운영 종료 확정(ENDED) 후 새 초과 건 → CENTRAL_ONLY
        tenantSnapshotRepository.saveAndFlush(
                TenantSnapshot.create(TenantStatus.ENDED, 5L, FIXED_NOW, FIXED_NOW, 5L, null, null, null));
        saveTheftHoldReport("rpt-hold-ended", "001-r-ended", FIXED_NOW.minus(Duration.ofHours(25)));

        assertThat(sendTheftHoldRealerts.execute()).isEqualTo(1);
        String endedPayload = jdbc.sql(
                        "SELECT payload::text FROM outbox_event WHERE event_type = 'EV-RPT-03' AND message_key = 'rpt-hold-ended'")
                .query(String.class)
                .single();
        JsonNode endedNode = json.readTree(endedPayload);
        assertThat(endedNode.path("params").path("realertScope").asString()).isEqualTo("CENTRAL_ONLY");
        assertThat(endedNode.path("targetRoles")).hasSize(1);
        assertThat(endedNode.path("targetRoles").get(0).asString()).isEqualTo("CENTRAL_MASTER");
    }

    @Test
    @DisplayName("F-RPT-09 D-RPT-20 10분 경과 PENDING 접수를 재확인해 확정(EV-RPT-01) 또는 미등록 거절(EV-RPT-04 INBOX_PUSH)로 정리한다")
    void rechecksPendingIntakesOlderThanTenMinutes() {
        // 1) 11분 전 PENDING → CONFIRMED + EV-RPT-01
        reportRepository.saveAndFlush(Report.createBreakdown(
                "rpt-pend-ok",
                "key-p-ok",
                CITIZEN_1,
                ReportSubType.BRAKE,
                "001-000501",
                "브레이크 고장입니다.",
                FIXED_NOW.minus(Duration.ofMinutes(11))));
        // 2) 11분 전 PENDING(202 안내 완료) → BIKE_NOT_REGISTERED + EV-RPT-04(INBOX_PUSH)
        Report unreg = Report.createBreakdown(
                "rpt-pend-unreg",
                "key-p-unreg",
                CITIZEN_1,
                ReportSubType.PEDAL,
                "001-000502",
                "페달 고장입니다.",
                FIXED_NOW.minus(Duration.ofMinutes(11)));
        unreg.markPendingGuided();
        reportRepository.saveAndFlush(unreg);
        // 3) 9분 전 PENDING → 아직 대상 아님
        reportRepository.saveAndFlush(Report.createBreakdown(
                "rpt-pend-young",
                "key-p-young",
                CITIZEN_1,
                ReportSubType.LOCK,
                "001-000503",
                "잠금 고장입니다.",
                FIXED_NOW.minus(Duration.ofMinutes(9))));

        when(rentalPort.reportBreakdown(eq("001-000501"), eq("rpt-pend-ok"), eq(ReportSubType.BRAKE), any()))
                .thenReturn(RentalIntakeOutcome.confirmed("INSPECTION_REQUESTED", "001-000501", false, false));
        when(rentalPort.reportBreakdown(eq("001-000502"), eq("rpt-pend-unreg"), eq(ReportSubType.PEDAL), any()))
                .thenReturn(RentalIntakeOutcome.rejected("REJECTED", "BIKE_NOT_REGISTERED", null));

        assertThat(recheckPendingIntakes.execute()).isEqualTo(2);

        assertThat(reportRepository.findById("rpt-pend-ok").orElseThrow().getIntakeStatus())
                .isEqualTo(IntakeStatus.CONFIRMED);
        assertThat(reportRepository.findById("rpt-pend-unreg").orElseThrow().getCloseReason())
                .isEqualTo(CloseReason.UNREGISTERED_BIKE);
        assertThat(reportRepository.findById("rpt-pend-young").orElseThrow().getIntakeStatus())
                .isEqualTo(IntakeStatus.PENDING);

        Integer ev1 = jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-01'")
                .query(Integer.class)
                .single();
        Integer ev4Push = jdbc.sql(
                        "SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-04' AND payload->'params'->>'channel' = 'INBOX_PUSH'")
                .query(Integer.class)
                .single();
        assertThat(ev1).isEqualTo(1);
        assertThat(ev4Push).isEqualTo(1);
    }

    @Test
    @DisplayName("F-RPT-09 D-RPT-20·21 10분 경과 PENDING 결정을 재확인해 수락(CLOSED·EV-RPT-02) 또는 거절(RECEIVED 복귀)을 반영한다")
    void rechecksPendingDecisionsOlderThanTenMinutes() {
        Instant oldTime = FIXED_NOW.minus(Duration.ofMinutes(15));
        // 1) 수락될 보정 대기 신고
        Report accReport = saveTheftHoldReport("rpt-dec-acc", "001-r-dacc", oldTime.minus(Duration.ofHours(1)));
        accReport.markCorrectionPending();
        reportRepository.saveAndFlush(accReport);
        decisionRepository.saveAndFlush(ReportDecision.createPendingForRental(
                "dec-acc",
                "rpt-dec-acc",
                DecisionKind.CORRECTION,
                HandlingMethod.RETURN_CORRECTION,
                "001-st-1",
                null,
                null,
                null,
                "보정 요청",
                "반납 보정 완료되었습니다.",
                ADMIN_1,
                UserRole.TENANT_MASTER,
                "req-acc",
                oldTime,
                ReportStatus.RECEIVED));

        // 2) 거절될 보정 대기 신고 → RECEIVED 복귀
        Report rejReport = saveTheftHoldReport("rpt-dec-rej", "001-r-drej", oldTime.minus(Duration.ofHours(1)));
        rejReport.markCorrectionPending();
        reportRepository.saveAndFlush(rejReport);
        decisionRepository.saveAndFlush(ReportDecision.createPendingForRental(
                "dec-rej",
                "rpt-dec-rej",
                DecisionKind.CORRECTION,
                HandlingMethod.RETURN_CORRECTION,
                "001-st-1",
                null,
                null,
                null,
                null,
                null,
                ADMIN_1,
                UserRole.TENANT_MASTER,
                "req-rej",
                oldTime,
                ReportStatus.RECEIVED));

        when(rentalPort.resolveUserReport(
                        eq("rpt-dec-acc"),
                        eq("dec-acc"),
                        eq(HandlingMethod.RETURN_CORRECTION),
                        eq("001-st-1"),
                        any(),
                        eq(ADMIN_1)))
                .thenReturn(RentalDecisionOutcome.accepted("FIXED", null));
        when(rentalPort.resolveUserReport(
                        eq("rpt-dec-rej"),
                        eq("dec-rej"),
                        eq(HandlingMethod.RETURN_CORRECTION),
                        eq("001-st-1"),
                        any(),
                        eq(ADMIN_1)))
                .thenReturn(RentalDecisionOutcome.rejected("REJECTED", "RENTAL_IN_USE", null));

        assertThat(recheckPendingDecisions.execute()).isEqualTo(2);

        Report closedAcc = reportRepository.findById("rpt-dec-acc").orElseThrow();
        assertThat(closedAcc.getStatus()).isEqualTo(ReportStatus.CLOSED);
        assertThat(closedAcc.getHoldReleasedAt()).isNotNull();
        assertThat(closedAcc.getPublicReply()).isEqualTo("반납 보정 완료되었습니다.");
        assertThat(decisionRepository.findById("dec-acc").orElseThrow().getStatus())
                .isEqualTo(DecisionStatus.ACCEPTED);

        Report revertedRej = reportRepository.findById("rpt-dec-rej").orElseThrow();
        assertThat(revertedRej.getStatus()).isEqualTo(ReportStatus.RECEIVED);
        assertThat(revertedRej.getFinalDecision()).isNull();
        assertThat(decisionRepository.findById("dec-rej").orElseThrow().getStatus())
                .isEqualTo(DecisionStatus.REJECTED);

        Integer ev2 = jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-02'")
                .query(Integer.class)
                .single();
        assertThat(ev2).isEqualTo(1);
    }
}
