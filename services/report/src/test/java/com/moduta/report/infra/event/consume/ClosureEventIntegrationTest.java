package com.moduta.report.infra.event.consume;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportSubType;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@IntegrationTest
@SpringBootTest
class ClosureEventIntegrationTest {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String CITIZEN_1 = "0193d4e7-1da0-7fa4-a501-000000000011";
    private static final Instant BASIS = Instant.parse("2026-12-24T05:00:00Z");

    @Autowired
    ClosureEventHandler handler;

    @Autowired
    ReportRepository reportRepository;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    private Report saveBreakdown(String id, String bikeNo, Instant receivedAt) {
        Report r = Report.createBreakdown(
                id, "key-" + id, CITIZEN_1, ReportSubType.BRAKE, bikeNo, "브레이크 고장입니다.", receivedAt);
        r.confirmIntake("INSPECTION_REQUESTED", bikeNo, false, false, receivedAt);
        return reportRepository.saveAndFlush(r);
    }

    private Report saveLoss(String id, String bikeNo, Instant receivedAt) {
        return reportRepository.saveAndFlush(
                Report.createLossNotInUse(id, "key-" + id, CITIZEN_1, bikeNo, "자전거가 보이지 않습니다.", receivedAt));
    }

    @Test
    @DisplayName("F-RPT-07 EV-FOP-02 입고 완료는 기준 시각 이하(<=) 고장·분실만 일괄 종료하고 EV-RPT-04(INBOX)를 발행하며 중복 수신은 무시한다")
    void intakeCompletedClosesReportsAtOrBeforeBasisAndIsIdempotent() throws Exception {
        // 같은 시각(<= 포함) 고장 + 이전 시각 분실 (같은 자전거에 고장 1건 + 분실 1건)
        saveBreakdown("rpt-fop-eq", "001-000101", BASIS);
        saveLoss("rpt-fop-before", "001-000101", BASIS.minusSeconds(60));
        // 이후 시각 고장은 다른 자전거에 등록해 기준 시각 비교 확인
        saveBreakdown("rpt-fop-after", "001-000102", BASIS.plusSeconds(1));

        ObjectNode payload = json.createObjectNode()
                .put("tenantId", "001")
                .put("intakeId", "intake-101")
                .put("bikeNo", "001-000101")
                .put("centerId", "center-1")
                .put("completedAt", BASIS.atOffset(KST).toString());
        EventEnvelope event = new EventEnvelope(UUID.randomUUID(), "EV-FOP-02", 1, BASIS.atOffset(KST), "001", payload);

        // 2 pod 동시 수신 → 두 호출 모두 예외 없이 완료되고 1회만 반영
        var outcomes = ConcurrentCalls.twice(() -> {
            handler.onCenterIntakeCompleted(event);
            return true;
        });
        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());

        // 기준 시각 이후 신고는 입고 완료가 기준 시각보다 이전이므로 닫히지 않음
        ObjectNode payloadAfter = json.createObjectNode()
                .put("tenantId", "001")
                .put("intakeId", "intake-102")
                .put("bikeNo", "001-000102")
                .put("centerId", "center-1")
                .put("completedAt", BASIS.atOffset(KST).toString());
        handler.onCenterIntakeCompleted(
                new EventEnvelope(UUID.randomUUID(), "EV-FOP-02", 1, BASIS.atOffset(KST), "001", payloadAfter));

        assertThat(reportRepository.findById("rpt-fop-eq").orElseThrow().getStatus())
                .isEqualTo(ReportStatus.CLOSED);
        assertThat(reportRepository.findById("rpt-fop-eq").orElseThrow().getCloseReason())
                .isEqualTo(CloseReason.INTAKE_DONE);
        assertThat(reportRepository.findById("rpt-fop-before").orElseThrow().getStatus())
                .isEqualTo(ReportStatus.CLOSED);
        assertThat(reportRepository.findById("rpt-fop-after").orElseThrow().getStatus())
                .isEqualTo(ReportStatus.RECEIVED);

        Integer closedCount = jdbc.sql("SELECT closed_count FROM closure_event WHERE intake_id = 'intake-101'")
                .query(Integer.class)
                .single();
        assertThat(closedCount).isEqualTo(2);

        Integer outboxCount = jdbc.sql(
                        "SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-04' AND payload->'params'->>'channel' = 'INBOX'")
                .query(Integer.class)
                .single();
        assertThat(outboxCount).isEqualTo(2);
    }

    @Test
    @DisplayName("F-RPT-07 EV-RNT-04 장기 미회수 Y는 기준 시각 이전(<) 고장·분실만 닫고, N은 닫거나 다시 열지 않는다")
    void longUnrecoveredClosesStrictlyBeforeBasisAndIgnoresFalse() {
        saveBreakdown("rpt-unrec-before", "001-000201", BASIS.minusSeconds(1));
        saveLoss("rpt-unrec-eq", "001-000201", BASIS);

        ObjectNode payloadY = json.createObjectNode()
                .put("bikeNo", "001-000201")
                .put("isLongUnrecovered", true)
                .put("longChangeSeq", 1)
                .put("changedAt", BASIS.atOffset(KST).toString());
        handler.onLongUnrecoveredChanged(
                new EventEnvelope(UUID.randomUUID(), "EV-RNT-04", 1, BASIS.atOffset(KST), "001", payloadY));

        assertThat(reportRepository.findById("rpt-unrec-before").orElseThrow().getStatus())
                .isEqualTo(ReportStatus.CLOSED);
        assertThat(reportRepository.findById("rpt-unrec-before").orElseThrow().getCloseReason())
                .isEqualTo(CloseReason.LONG_UNRECOVERED);
        assertThat(reportRepository.findById("rpt-unrec-eq").orElseThrow().getStatus())
                .isEqualTo(ReportStatus.RECEIVED);

        // N 수신 → 이미 닫힌 신고를 다시 열지 않고 열린 신고도 닫지 않음
        ObjectNode payloadN = json.createObjectNode()
                .put("bikeNo", "001-000201")
                .put("isLongUnrecovered", false)
                .put("longChangeSeq", 2)
                .put("changedAt", BASIS.plusSeconds(60).atOffset(KST).toString());
        handler.onLongUnrecoveredChanged(new EventEnvelope(
                UUID.randomUUID(), "EV-RNT-04", 1, BASIS.plusSeconds(60).atOffset(KST), "001", payloadN));

        assertThat(reportRepository.findById("rpt-unrec-before").orElseThrow().getStatus())
                .isEqualTo(ReportStatus.CLOSED);
        assertThat(reportRepository.findById("rpt-unrec-eq").orElseThrow().getStatus())
                .isEqualTo(ReportStatus.RECEIVED);

        Integer changeRows = jdbc.sql("SELECT count(*) FROM unrecovered_change WHERE bike_no = '001-000201'")
                .query(Integer.class)
                .single();
        assertThat(changeRows).isEqualTo(2);
    }

    @Test
    @DisplayName("F-RPT-07 EV-BIK-03 고장 신고 사유 해제는 기준 시각 이전(<) 고장만 닫고 분실 및 같은 시각 고장은 유지한다")
    void breakdownClearedClosesOnlyBreakdownStrictlyBeforeBasis() {
        saveBreakdown("rpt-clr-before", "001-000301", BASIS.minusSeconds(1));
        saveLoss("rpt-clr-loss", "001-000301", BASIS.minusSeconds(10));
        saveBreakdown("rpt-clr-eq", "001-000302", BASIS);

        ObjectNode payload = json.createObjectNode()
                .put("bikeNo", "001-000301")
                .put("submittedAt", BASIS.atOffset(KST).toString());
        EventEnvelope event = new EventEnvelope(UUID.randomUUID(), "EV-BIK-03", 1, BASIS.atOffset(KST), "001", payload);

        // 동일 이벤트 2회 수신 → 1회만 처리
        handler.onBreakdownReportCleared(event);
        handler.onBreakdownReportCleared(
                new EventEnvelope(UUID.randomUUID(), "EV-BIK-03", 1, BASIS.atOffset(KST), "001", payload));

        // 같은 시각 고장(001-000302) → 기준 시각 미만(<)이 아니므로 유지
        ObjectNode payloadEq = json.createObjectNode()
                .put("bikeNo", "001-000302")
                .put("submittedAt", BASIS.atOffset(KST).toString());
        handler.onBreakdownReportCleared(
                new EventEnvelope(UUID.randomUUID(), "EV-BIK-03", 1, BASIS.atOffset(KST), "001", payloadEq));

        assertThat(reportRepository.findById("rpt-clr-before").orElseThrow().getStatus())
                .isEqualTo(ReportStatus.CLOSED);
        assertThat(reportRepository.findById("rpt-clr-before").orElseThrow().getCloseReason())
                .isEqualTo(CloseReason.BREAKDOWN_CLEARED);
        assertThat(reportRepository.findById("rpt-clr-eq").orElseThrow().getStatus())
                .isEqualTo(ReportStatus.RECEIVED);
        assertThat(reportRepository.findById("rpt-clr-loss").orElseThrow().getStatus())
                .isEqualTo(ReportStatus.RECEIVED);

        Integer outboxCount = jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-04'")
                .query(Integer.class)
                .single();
        assertThat(outboxCount).isEqualTo(1);
    }
}
