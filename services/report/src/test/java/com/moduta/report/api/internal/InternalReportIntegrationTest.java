package com.moduta.report.api.internal;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportSubType;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class InternalReportIntegrationTest {

    private static final String TARGETS_URL = "/internal/report/recovery-targets";
    private static final String ELIGIBILITY_URL = "/internal/report/reports/{reportId}/recovery-eligibility";
    private static final String CITIZEN_1 = "0193d4e7-1da0-7fa4-a501-000000000011";
    private static final Instant NOW = Instant.parse("2026-12-24T06:00:00Z");

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    ReportRepository reportRepository;

    private static TrustedRequests fromFieldOps() {
        return TrustedRequests.fromService(ServiceModule.FIELD_OPS, TestNumbers.SEOUL)
                .tenant(TestNumbers.SEOUL);
    }

    private Report saveRecoveryNeeded(String id, String bikeNo, String content) {
        Report r = Report.createBreakdown(id, "key-" + id, CITIZEN_1, ReportSubType.BRAKE, bikeNo, content, NOW);
        r.confirmIntake("INSPECTION_REQUESTED", bikeNo, false, false, NOW);
        r.applyAcceptedDecision(DecisionKind.RECOVERY_NEEDED, null, false, NOW);
        return reportRepository.saveAndFlush(r);
    }

    @Test
    @DisplayName("F-RPT-06 API-RPT-13 회수 필요 신고 목록은 CONFIRMED·IN_PROGRESS·RECOVERY_NEEDED만 오름차순 커서 페이징하고 내용은 100자로 요약한다")
    void listRecoveryTargetsFiltersAndPaginates() throws Exception {
        String longContent = "가".repeat(99) + "🚲고장";
        saveRecoveryNeeded("rpt-rec-a", "001-000101", longContent);
        saveRecoveryNeeded("rpt-rec-b", "001-000102", "페달 고장입니다.");
        saveRecoveryNeeded("rpt-rec-c", "001-000103", "잠금 고장입니다.");

        // RECEIVED 상태는 제외
        Report received = Report.createBreakdown(
                "rpt-rec-d", "key-d", CITIZEN_1, ReportSubType.LOCK, "001-000104", "접수만 된 신고", NOW);
        received.confirmIntake("INSPECTION_REQUESTED", "001-000104", false, false, NOW);
        reportRepository.saveAndFlush(received);

        // 1페이지(size=2) → rpt-rec-a(코드 포인트 100자 요약, 이모지 서로게이트 보존), rpt-rec-b + nextCursor
        MvcResult page1 = mvc.perform(get(TARGETS_URL).param("size", "2").with(fromFieldOps()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].reportId").value("rpt-rec-a"))
                .andExpect(jsonPath("$.data[0].contentSummary").value("가".repeat(99) + "🚲"))
                .andExpect(jsonPath("$.data[1].reportId").value("rpt-rec-b"))
                .andExpect(jsonPath("$.page.nextCursor").isNotEmpty())
                .andReturn();

        String nextCursor = json.readTree(page1.getResponse().getContentAsString())
                .path("page")
                .path("nextCursor")
                .asString();

        // 2페이지 → rpt-rec-c, nextCursor=null
        mvc.perform(get(TARGETS_URL)
                        .param("size", "2")
                        .param("cursor", nextCursor)
                        .with(fromFieldOps()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].reportId").value("rpt-rec-c"))
                .andExpect(jsonPath("$.page.nextCursor").doesNotExist());

        // size 범위 초과 → 400 RPT_INVALID_INPUT
        mvc.perform(get(TARGETS_URL).param("size", "501").with(fromFieldOps()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_INVALID_INPUT"));
    }

    @Test
    @DisplayName(
            "F-RPT-06 API-RPT-14 E1·E2 회수 배정 전 단건 검증은 가능 여부와 사유(REPORT_NOT_FOUND·NOT_IN_PROGRESS·NOT_RECOVERY_DECISION)를 200으로 답한다")
    void checkRecoveryEligibilityCoversEligibleAndAllIneligibleReasons() throws Exception {
        saveRecoveryNeeded("rpt-elig-ok", "001-000201", "브레이크 불량입니다.");

        // RECEIVED → NOT_IN_PROGRESS
        Report received = Report.createBreakdown(
                "rpt-elig-rec", "key-rec", CITIZEN_1, ReportSubType.PEDAL, "001-000202", "페달 불량입니다.", NOW);
        received.confirmIntake("INSPECTION_REQUESTED", "001-000202", false, false, NOW);
        reportRepository.saveAndFlush(received);

        // IN_PROGRESS + finalDecision=null (보정 대기) → NOT_RECOVERY_DECISION
        Report corrPending = Report.createReturnIssue(
                "rpt-elig-corr",
                "key-corr",
                CITIZEN_1,
                "001-r-1",
                "반납이 안 됩니다.",
                new BigDecimal("37.5665"),
                new BigDecimal("126.978"),
                "001-st-1",
                null,
                NOW);
        corrPending.confirmIntake("THEFT_HOLD", "001-000203", true, true, NOW);
        corrPending.markCorrectionPending();
        reportRepository.saveAndFlush(corrPending);

        // PENDING 접수 건 → REPORT_NOT_FOUND
        reportRepository.saveAndFlush(Report.createBreakdown(
                "rpt-elig-pend", "key-pend", CITIZEN_1, ReportSubType.LOCK, "001-000204", "잠금 불량입니다.", NOW));

        mvc.perform(get(ELIGIBILITY_URL, "rpt-elig-ok").with(fromFieldOps()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isEligible").value(true))
                .andExpect(jsonPath("$.data.ineligibleReason").doesNotExist())
                .andExpect(jsonPath("$.data.bikeNo").value("001-000201"));

        mvc.perform(get(ELIGIBILITY_URL, "rpt-elig-missing").with(fromFieldOps()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isEligible").value(false))
                .andExpect(jsonPath("$.data.ineligibleReason").value("REPORT_NOT_FOUND"));

        mvc.perform(get(ELIGIBILITY_URL, "rpt-elig-pend").with(fromFieldOps()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isEligible").value(false))
                .andExpect(jsonPath("$.data.ineligibleReason").value("REPORT_NOT_FOUND"));

        mvc.perform(get(ELIGIBILITY_URL, "rpt-elig-rec").with(fromFieldOps()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isEligible").value(false))
                .andExpect(jsonPath("$.data.ineligibleReason").value("NOT_IN_PROGRESS"));

        mvc.perform(get(ELIGIBILITY_URL, "rpt-elig-corr").with(fromFieldOps()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isEligible").value(false))
                .andExpect(jsonPath("$.data.ineligibleReason").value("NOT_RECOVERY_DECISION"));
    }

    @Test
    @DisplayName("F-RPT-06 E1 허용되지 않은 호출자(403 RPT_FORBIDDEN)와 타 지역 헤더(403 RPT_REGION_MISMATCH)를 차단한다")
    void internalApiRejectsWrongCallerAndWrongTenant() throws Exception {
        mvc.perform(get(TARGETS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.RENTAL_REGIONAL, TestNumbers.SEOUL)
                                .tenant(TestNumbers.SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_FORBIDDEN"));

        mvc.perform(get(TARGETS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.FIELD_OPS, new TenantId("002"))
                                .tenant(new TenantId("002"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_REGION_MISMATCH"));
    }
}
