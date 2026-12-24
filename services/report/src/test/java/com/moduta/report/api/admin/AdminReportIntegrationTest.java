package com.moduta.report.api.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.report.application.port.RentalPort;
import com.moduta.report.application.port.RentalPort.RentalDecisionOutcome;
import com.moduta.report.domain.closure.ClosureEvent;
import com.moduta.report.domain.closure.ClosureEventRepository;
import com.moduta.report.domain.copy.TenantSnapshot;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.HandlingMethod;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.SiteResult;
import com.moduta.report.domain.report.UnlockTarget;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class AdminReportIntegrationTest {

    private static final String ADMIN_REPORTS_URL = "/admin/report/reports";
    private static final String CENTRAL_REPORTS_URL = "/central/report/reports";
    private static final String CENTRAL_SUMMARY_URL = "/central/report/unprocessed-summary";

    private static final String CITIZEN_1 = "0193d4e7-1da0-7fa4-a501-000000000011";
    private static final String TENANT_ADMIN_1 = "0193d4e7-1da0-7fa4-a501-000000000101";
    private static final String CENTRAL_MASTER_1 = "0193d4e7-1da0-7fa4-a501-000000000201";
    private static final String CENTRAL_GENERAL_1 = "0193d4e7-1da0-7fa4-a501-000000000202";

    private static final Instant FIXED_NOW = Instant.parse("2026-12-24T06:00:00Z");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @MockitoBean
    Clock clock;

    @Autowired
    ReportRepository reportRepository;

    @Autowired
    ClosureEventRepository closureEventRepository;

    @Autowired
    TenantSnapshotRepository tenantSnapshotRepository;

    @MockitoBean
    RentalPort rentalPort;

    @BeforeEach
    void fixClock() {
        when(clock.instant()).thenReturn(FIXED_NOW);
    }

    private static TrustedRequests tenantAdmin(UserRole role) {
        return TrustedRequests.fromGateway()
                .tenant(TestNumbers.SEOUL)
                .user(role, TENANT_ADMIN_1)
                .header(ModutaHeaders.USER_TENANT_ID, "001")
                .header(ModutaHeaders.REQUEST_ID, "req-" + UUID.randomUUID());
    }

    private static TrustedRequests otherTenantAdmin() {
        return TrustedRequests.fromGateway()
                .tenant(TestNumbers.SEOUL)
                .user(UserRole.TENANT_MASTER, TENANT_ADMIN_1)
                .header(ModutaHeaders.USER_TENANT_ID, "002")
                .header(ModutaHeaders.REQUEST_ID, "req-" + UUID.randomUUID());
    }

    private static TrustedRequests centralMaster() {
        return TrustedRequests.fromGateway()
                .tenant(TestNumbers.SEOUL)
                .user(UserRole.CENTRAL_MASTER, CENTRAL_MASTER_1)
                .header(ModutaHeaders.REQUEST_ID, "req-" + UUID.randomUUID());
    }

    private static TrustedRequests centralGeneral() {
        return TrustedRequests.fromGateway()
                .tenant(TestNumbers.SEOUL)
                .user(UserRole.CENTRAL_GENERAL, CENTRAL_GENERAL_1)
                .header(ModutaHeaders.REQUEST_ID, "req-" + UUID.randomUUID());
    }

    private Report saveConfirmedInquiry(String id, Instant receivedAt) {
        return reportRepository.saveAndFlush(
                Report.createInquiry(id, "key-" + id, CITIZEN_1, "기타 문의 내용입니다.", receivedAt));
    }

    private Report saveConfirmedBreakdown(String id, String bikeNo, Instant receivedAt) {
        Report r = Report.createBreakdown(
                id, "key-" + id, CITIZEN_1, ReportSubType.BRAKE, bikeNo, "브레이크가 고장났습니다.", receivedAt);
        r.confirmIntake("INSPECTION_REQUESTED", bikeNo, false, false, receivedAt);
        return reportRepository.saveAndFlush(r);
    }

    private Report saveConfirmedReturnIssue(String id, String rentalId, String bikeNo, Instant receivedAt) {
        Report r = Report.createReturnIssue(
                id,
                "key-" + id,
                CITIZEN_1,
                rentalId,
                "반납이 완료되지 않습니다.",
                new BigDecimal("37.5665"),
                new BigDecimal("126.978"),
                "001-st-1",
                null,
                receivedAt);
        r.confirmIntake("THEFT_HOLD", bikeNo, true, true, receivedAt);
        return reportRepository.saveAndFlush(r);
    }

    private Report saveConfirmedTempLockUnlockFail(String id, String rentalId, String bikeNo, Instant receivedAt) {
        Report r = Report.createUnlockFail(
                id,
                "key-" + id,
                CITIZEN_1,
                UnlockTarget.TEMP_LOCK,
                rentalId,
                null,
                "임시잠금이 풀리지 않습니다.",
                null,
                null,
                receivedAt);
        r.confirmIntake("THEFT_HOLD", bikeNo, true, true, receivedAt);
        return reportRepository.saveAndFlush(r);
    }

    private Report saveConfirmedLossNotInUse(String id, String bikeNo, Instant receivedAt) {
        return reportRepository.saveAndFlush(
                Report.createLossNotInUse(id, "key-" + id, CITIZEN_1, bikeNo, "자전거가 보이지 않습니다.", receivedAt));
    }

    @Test
    @DisplayName("F-RPT-02 R-RPT-01 운영 중에는 지자체 관리자만, 운영 종료 확정(ENDED) 뒤에는 중앙 MASTER만 목록·상세를 조회한다")
    void roleAndTenantEndedSwitchForAdminAndCentral() throws Exception {
        Instant now = clock.instant();
        saveConfirmedInquiry("rpt-switch-1", now.minus(Duration.ofHours(2)));

        // 운영 중: 소속 지자체 MASTER·GENERAL 허용, 타 지자체 관리자 403, 중앙 MASTER 403 RPT_TENANT_NOT_ENDED, 중앙 GENERAL 403
        mvc.perform(get(ADMIN_REPORTS_URL).with(tenantAdmin(UserRole.TENANT_GENERAL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));

        mvc.perform(get(ADMIN_REPORTS_URL).with(otherTenantAdmin()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_FORBIDDEN"));

        mvc.perform(get(CENTRAL_REPORTS_URL).with(centralMaster()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_TENANT_NOT_ENDED"));

        mvc.perform(get(CENTRAL_REPORTS_URL).with(centralGeneral()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_FORBIDDEN"));

        // 운영 종료 확정(ENDED) 반영
        tenantSnapshotRepository.saveAndFlush(
                TenantSnapshot.create(TenantStatus.ENDED, 5L, now, now, 5L, null, null, null));

        // ENDED 뒤: 지자체 관리자 403 RPT_TENANT_ENDED, 중앙 MASTER 200 OK
        mvc.perform(get(ADMIN_REPORTS_URL).with(tenantAdmin(UserRole.TENANT_MASTER)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_TENANT_ENDED"));

        mvc.perform(get(CENTRAL_REPORTS_URL).with(centralMaster()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));

        mvc.perform(get(CENTRAL_REPORTS_URL + "/rpt-switch-1").with(centralMaster()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reportId").value("rpt-switch-1"));
    }

    @Test
    @DisplayName("F-RPT-02 E2·D-RPT-05 기간 역전 400, 24시간 초과 장기 미처리 필터, 커서 페이징, PENDING 제외, 입고 센터 상세를 검증한다")
    void adminListFiltersCursorAndDetailWithClosureCenter() throws Exception {
        Instant now = clock.instant();
        // 1) 25시간 전 (장기 미처리 O)
        saveConfirmedBreakdown("rpt-list-1", "001-000101", now.minus(Duration.ofHours(25)));
        // 2) 정확히 24시간 전 (D-RPT-05: 고정 시계 기준 정확히 24시간이면 장기 미처리 제외)
        saveConfirmedBreakdown("rpt-list-2", "001-000102", now.minus(Duration.ofHours(24)));
        // 3) 입고 완료 종결 건 (상세 closure.centerId 검증)
        Report closed = saveConfirmedBreakdown("rpt-list-3", "001-000103", now.minus(Duration.ofHours(10)));
        ClosureEvent intakeEvent = closureEventRepository.saveAndFlush(ClosureEvent.forIntakeDone(
                "001-000103", now.minus(Duration.ofHours(5)), "intake-103", "center-seoul-1", UUID.randomUUID()));
        closed.closeByEvent(CloseReason.INTAKE_DONE, intakeEvent.getClosureEventId(), now.minus(Duration.ofHours(5)));
        reportRepository.saveAndFlush(closed);
        // 4) PENDING 접수 건 (관리자 목록·상세에서 제외)
        reportRepository.saveAndFlush(Report.createBreakdown(
                "rpt-list-pending", "key-pending", CITIZEN_1, ReportSubType.LOCK, "001-000104", "잠금 고장입니다.", now));

        // E2: receivedFrom > receivedTo → 400 RPT_INVALID_PERIOD
        mvc.perform(get(ADMIN_REPORTS_URL)
                        .param("receivedFrom", "2026-12-25")
                        .param("receivedTo", "2026-12-20")
                        .with(tenantAdmin(UserRole.TENANT_MASTER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_INVALID_PERIOD"));

        // 장기 미처리 필터: rpt-list-1만 반환
        mvc.perform(get(ADMIN_REPORTS_URL).param("isLongPending", "true").with(tenantAdmin(UserRole.TENANT_MASTER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].reportId").value("rpt-list-1"))
                .andExpect(jsonPath("$.data[0].isLongPending").value(true));

        // 커서 페이징 (size=2 → 2건 + nextCursor → 다음 페이지 1건)
        MvcResult page1 = mvc.perform(
                        get(ADMIN_REPORTS_URL).param("size", "2").with(tenantAdmin(UserRole.TENANT_MASTER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.page.nextCursor").isNotEmpty())
                .andReturn();
        String nextCursor = json.readTree(page1.getResponse().getContentAsString())
                .path("page")
                .path("nextCursor")
                .asString();

        mvc.perform(get(ADMIN_REPORTS_URL)
                        .param("size", "2")
                        .param("cursor", nextCursor)
                        .with(tenantAdmin(UserRole.TENANT_MASTER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.page.nextCursor").doesNotExist());

        // PENDING 상세 조회 → 404 RPT_REPORT_NOT_FOUND
        mvc.perform(get(ADMIN_REPORTS_URL + "/rpt-list-pending").with(tenantAdmin(UserRole.TENANT_MASTER)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RPT_REPORT_NOT_FOUND"));

        // 입고 완료 상세 조회 → closure.centerId 노출
        mvc.perform(get(ADMIN_REPORTS_URL + "/rpt-list-3").with(tenantAdmin(UserRole.TENANT_MASTER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.closure.closeReason").value("INTAKE_DONE"))
                .andExpect(jsonPath("$.data.closure.centerId").value("center-seoul-1"));
    }

    @Test
    @DisplayName("F-RPT-03 즉시 결정(RECOVERY_NEEDED·ANSWERED·NO_ISSUE)과 이용·반납 NO_ISSUE(CLOSE_ONLY) 보류 해제를 검증한다")
    void immediateDecisionsAndUsageReturnCloseOnly() throws Exception {
        Instant now = clock.instant();
        saveConfirmedBreakdown("rpt-rec-1", "001-000201", now.minus(Duration.ofHours(1)));
        saveConfirmedInquiry("rpt-inq-1", now.minus(Duration.ofHours(1)));
        saveConfirmedReturnIssue("rpt-ret-noissue", "001-r-noissue", "001-000202", now.minus(Duration.ofHours(1)));

        // 1) RECOVERY_NEEDED (답변 없음 → EV-RPT-02 미발행, IN_PROGRESS)
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-rec-1/decisions")
                        .with(tenantAdmin(UserRole.TENANT_GENERAL))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":1,"decision":"RECOVERY_NEEDED","memo":"현장 회수 필요"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.data.finalDecision").value("RECOVERY_NEEDED"))
                .andExpect(jsonPath("$.data.decisionStatus").value("ACCEPTED"));

        // 2) ANSWERED (답변 필수 → CLOSED + EV-RPT-02 발행)
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-inq-1/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":1,"decision":"ANSWERED","publicReply":"안내드렸습니다."}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.finalDecision").value("ANSWERED"))
                .andExpect(jsonPath("$.data.publicReply").value("안내드렸습니다."));

        // 3) USAGE_RETURN NO_ISSUE → API-RNT-30 CLOSE_ONLY 호출 + 도난 보류 해제 + CLOSED
        when(rentalPort.resolveUserReport(
                        eq("rpt-ret-noissue"),
                        any(),
                        eq(HandlingMethod.CLOSE_ONLY),
                        eq(null),
                        eq(null),
                        eq(TENANT_ADMIN_1)))
                .thenReturn(RentalDecisionOutcome.accepted("CLOSED", null));

        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-ret-noissue/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":1,"decision":"NO_ISSUE","publicReply":"정상 반납 확인되었습니다."}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.rentalResult").value("CLOSED"));

        Report closedUsage = reportRepository.findById("rpt-ret-noissue").orElseThrow();
        assertThat(closedUsage.getHoldReleasedAt()).isNotNull();

        Integer replyEvents = jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-02'")
                .query(Integer.class)
                .single();
        assertThat(replyEvents).isEqualTo(2);
    }

    @Test
    @DisplayName("F-RPT-03 D-RPT-21·25 보정 연계 FIX_ACCEPTED 종결, 임시잠금 해제 실패 현장 확인 시각 필수·마이크로초 절삭을 검증한다")
    void correctionFixAcceptedAndTempLockSiteCheckedAtRule() throws Exception {
        Instant now = clock.instant();
        saveConfirmedReturnIssue("rpt-fix-acc", "001-r-fixacc", "001-000301", now.minus(Duration.ofHours(1)));
        saveConfirmedTempLockUnlockFail("rpt-templock", "001-r-tl", "001-000302", now.minus(Duration.ofHours(1)));

        // 1) FIX_ACCEPTED → CLOSED + resultDetail JSON 객체
        when(rentalPort.resolveUserReport(
                        eq("rpt-fix-acc"),
                        any(),
                        eq(HandlingMethod.RETURN_CORRECTION),
                        eq("001-st-10"),
                        eq(null),
                        eq(TENANT_ADMIN_1)))
                .thenReturn(RentalDecisionOutcome.accepted(
                        "FIX_ACCEPTED", "{\"fee\":{\"feeRevision\":2,\"isFeeChanged\":true}}"));

        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-fix-acc/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version":1,
                                  "decision":"CORRECTION",
                                  "handlingMethod":"RETURN_CORRECTION",
                                  "returnStationId":"001-st-10",
                                  "publicReply":"반납 보정 및 요금 정정 접수되었습니다."
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.rentalResult").value("FIX_ACCEPTED"))
                .andExpect(jsonPath("$.data.resultDetail.fee.feeRevision").value(2));

        // 2) D-RPT-25: TEMP_LOCK + RETURN_CORRECTION에서 siteCheckedAt 누락 → 409 RPT_DECISION_NOT_ALLOWED
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-templock/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version":1,
                                  "decision":"CORRECTION",
                                  "handlingMethod":"RETURN_CORRECTION",
                                  "returnStationId":"001-st-10"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_DECISION_NOT_ALLOWED"));

        // 미래 시각 → 400 RPT_INVALID_INPUT
        String futureTime = OffsetDateTime.ofInstant(now.plusSeconds(300), ZoneOffset.ofHours(9))
                .toString();
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-templock/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version":1,
                                  "decision":"CORRECTION",
                                  "handlingMethod":"RETURN_CORRECTION",
                                  "returnStationId":"001-st-10",
                                  "siteCheckedAt":"%s"
                                }
                                """.formatted(futureTime)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_INVALID_INPUT"));

        // 유효한 siteCheckedAt(나노초 포함) → 마이크로초 절삭 후 rental 전달
        when(rentalPort.resolveUserReport(
                        eq("rpt-templock"),
                        any(),
                        eq(HandlingMethod.RETURN_CORRECTION),
                        eq("001-st-10"),
                        any(),
                        eq(TENANT_ADMIN_1)))
                .thenReturn(RentalDecisionOutcome.accepted("FIXED", null));

        String validTime = "2026-12-20T10:15:30.123456789+09:00";
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-templock/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version":1,
                                  "decision":"CORRECTION",
                                  "handlingMethod":"RETURN_CORRECTION",
                                  "returnStationId":"001-st-10",
                                  "siteCheckedAt":"%s"
                                }
                                """.formatted(validTime)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));

        ArgumentCaptor<Instant> checkedAtCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(rentalPort)
                .resolveUserReport(
                        eq("rpt-templock"),
                        any(),
                        eq(HandlingMethod.RETURN_CORRECTION),
                        eq("001-st-10"),
                        checkedAtCaptor.capture(),
                        eq(TENANT_ADMIN_1));
        assertThat(checkedAtCaptor.getValue()).isEqualTo(Instant.parse("2026-12-20T01:15:30.123456Z"));
    }

    @Test
    @DisplayName("F-RPT-03 E3·D-RPT-21 보정 연계 거절 시 200 REJECTED·접수 복귀, 무응답 시 202 PENDING 후 재요청에서 기존 번호로 확인한다")
    void correctionRejectionRevertsAndPendingRechecksSameDecisionId() throws Exception {
        Instant now = clock.instant();
        saveConfirmedReturnIssue("rpt-rej-1", "001-r-rej", "001-000401", now.minus(Duration.ofHours(1)));
        saveConfirmedReturnIssue("rpt-pend-1", "001-r-pend", "001-000402", now.minus(Duration.ofHours(1)));

        // 1) 명시적 거절 → 200 REJECTED, 상태 RECEIVED 복귀, 답변 미저장
        when(rentalPort.resolveUserReport(
                        eq("rpt-rej-1"), any(), eq(HandlingMethod.RETURN_CORRECTION), eq("001-st-1"), any(), any()))
                .thenReturn(RentalDecisionOutcome.rejected(
                        "REJECTED", "RENTAL_IN_USE", "{\"rental\":{\"status\":\"IN_USE\"}}"));

        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-rej-1/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version":1,
                                  "decision":"CORRECTION",
                                  "handlingMethod":"RETURN_CORRECTION",
                                  "returnStationId":"001-st-1",
                                  "publicReply":"거절되면 저장되지 않아야 합니다."
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.decisionStatus").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectCode").value("RENTAL_IN_USE"))
                .andExpect(jsonPath("$.data.status").value("RECEIVED"))
                .andExpect(jsonPath("$.data.publicReply").doesNotExist())
                .andExpect(jsonPath("$.data.resultDetail.rental.status").value("IN_USE"));

        // 2) 무응답 → 즉시 1회 재시도 → 202 PENDING (IN_PROGRESS 유지) → 다음 요청에서 기존 decisionId 재확인 → 수락 확인 시 409
        // RPT_DECISION_ALREADY_ACCEPTED
        when(rentalPort.resolveUserReport(
                        eq("rpt-pend-1"), any(), eq(HandlingMethod.RETURN_CORRECTION), eq("001-st-1"), any(), any()))
                .thenReturn(RentalDecisionOutcome.unavailable())
                .thenReturn(RentalDecisionOutcome.unavailable())
                .thenReturn(RentalDecisionOutcome.accepted("FIXED", null));

        MvcResult pendingRes = mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-pend-1/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version":1,
                                  "decision":"CORRECTION",
                                  "handlingMethod":"RETURN_CORRECTION",
                                  "returnStationId":"001-st-1"
                                }
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.decisionStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"))
                .andReturn();
        String pendingDecisionId = json.readTree(pendingRes.getResponse().getContentAsString())
                .path("data")
                .path("decisionId")
                .asString();

        // 반대 결정(NO_ISSUE) 시도 → 새 결정 만들지 않고 기존 pendingDecisionId로 확인 → ACCEPTED 확정 후 409 RPT_DECISION_ALREADY_ACCEPTED
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-pend-1/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":2,"decision":"NO_ISSUE","publicReply":"반대 결정 시도"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_DECISION_ALREADY_ACCEPTED"));

        verify(rentalPort, times(3))
                .resolveUserReport(
                        eq("rpt-pend-1"),
                        eq(pendingDecisionId),
                        eq(HandlingMethod.RETURN_CORRECTION),
                        any(),
                        any(),
                        any());

        // 상세에서 최종 CLOSED 확인
        mvc.perform(get(ADMIN_REPORTS_URL + "/rpt-pend-1").with(tenantAdmin(UserRole.TENANT_MASTER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.finalDecision").value("CORRECTION"));
    }

    @Test
    @DisplayName("F-RPT-03 A2 분실 현장 확인(NO_CHANGE·RELOCATED)과 동시 결정 선점(ConcurrentCalls)을 검증한다")
    void siteCheckAndConcurrentDecisions() throws Exception {
        Instant now = clock.instant();
        saveConfirmedLossNotInUse("rpt-site-reloc", "001-000501", now.minus(Duration.ofHours(1)));
        saveConfirmedInquiry("rpt-concurrent", now.minus(Duration.ofHours(1)));

        when(rentalPort.submitSiteCheck(
                        eq("001-000501"),
                        eq("rpt-site-reloc"),
                        any(),
                        eq(SiteResult.RELOCATED),
                        any(),
                        eq("001-st-77")))
                .thenReturn(RentalDecisionOutcome.accepted(
                        "RELOCATED", "{\"bike\":{\"bikeNo\":\"001-000501\",\"currentStationId\":\"001-st-77\"}}"));

        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-site-reloc/decisions")
                        .with(tenantAdmin(UserRole.TENANT_GENERAL))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version":1,
                                  "decision":"SITE_CHECK",
                                  "siteResult":"RELOCATED",
                                  "siteCheckedAt":"2026-12-20T10:00:00+09:00",
                                  "siteStationId":"001-st-77"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.rentalResult").value("RELOCATED"))
                .andExpect(jsonPath("$.data.resultDetail.bike.currentStationId").value("001-st-77"));

        // 동시 2건 처리 결정 → 정확히 1건만 200, 나머지 1건은 409
        List<Integer> statuses = ConcurrentCalls.twice(
                        () -> mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-concurrent/decisions")
                                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("""
                                {"version":1,"decision":"ANSWERED","publicReply":"동시 처리 테스트 답변입니다."}
                                """))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .stream()
                .map(ConcurrentCalls.Outcome::value)
                .toList();

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
    }

    @Test
    @DisplayName("F-RPT-03 A3·D-RPT-11 공개 답변 NEW→EDIT→동일 내용 멱등(null), EV-RPT-02 본문 미포함, 중앙 MASTER 종결 건 409를 검증한다")
    void replySaveIdempotencyEventAndCentralClosedRestriction() throws Exception {
        Instant now = clock.instant();
        saveConfirmedInquiry("rpt-reply-1", now.minus(Duration.ofHours(1)));

        // 1) 첫 답변 → NEW, replySeq=1, version=2, EV-RPT-02 발행(본문 미포함)
        mvc.perform(put(ADMIN_REPORTS_URL + "/rpt-reply-1/reply")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":1,"publicReply":"첫 번째 공개 답변입니다."}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECEIVED"))
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.replySeq").value(1))
                .andExpect(jsonPath("$.data.changeKind").value("NEW"));

        // 2) 동일 내용 재요청 → changeKind=null, version=2 유지, 추가 이벤트 없음
        mvc.perform(put(ADMIN_REPORTS_URL + "/rpt-reply-1/reply")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":2,"publicReply":"첫 번째 공개 답변입니다."}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.replySeq").value(1))
                .andExpect(jsonPath("$.data.changeKind").doesNotExist());

        // 3) 수정 답변 → EDIT, replySeq=2, version=3
        mvc.perform(put(ADMIN_REPORTS_URL + "/rpt-reply-1/reply")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":2,"publicReply":"수정된 공개 답변입니다."}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(3))
                .andExpect(jsonPath("$.data.replySeq").value(2))
                .andExpect(jsonPath("$.data.changeKind").value("EDIT"));

        List<String> payloads = jdbc.sql(
                        "SELECT payload::text FROM outbox_event WHERE event_type = 'EV-RPT-02' ORDER BY created_at ASC")
                .query(String.class)
                .list();
        assertThat(payloads).hasSize(2);
        JsonNode firstEvent = json.readTree(payloads.get(0));
        assertThat(firstEvent.path("alertType").asString()).isEqualTo("RPT_REPLY");
        assertThat(firstEvent.path("causeId").asString()).isEqualTo("rpt-reply-1:1");
        assertThat(firstEvent.path("params").path("changeKind").asString()).isEqualTo("NEW");
        assertThat(firstEvent.toString()).doesNotContain("첫 번째 공개 답변");

        // 신고를 ANSWERED로 닫은 뒤 운영 종료 확정(ENDED) → 중앙 MASTER의 종결 건 답변 수정은 409 RPT_REPLY_NOT_ALLOWED(D-RPT-11)
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-reply-1/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":3,"decision":"ANSWERED","publicReply":"수정된 공개 답변입니다."}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));

        tenantSnapshotRepository.saveAndFlush(
                TenantSnapshot.create(TenantStatus.ENDED, 5L, now, now, 5L, null, null, null));

        mvc.perform(put(CENTRAL_REPORTS_URL + "/rpt-reply-1/reply")
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":4,"publicReply":"종결 건 수정 시도"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_REPLY_NOT_ALLOWED"));
    }

    @Test
    @DisplayName("F-RPT-05 API-RPT-12 미처리·장기 미처리 집계는 운영 상태와 무관하게 중앙 MASTER·GENERAL에게 개인정보 없이 건수만 답한다")
    void unprocessedSummaryCountsAndPermissions() throws Exception {
        Instant now = clock.instant();
        // RECEIVED 2건 (1건 25h 장기, 1건 2h 일반)
        saveConfirmedInquiry("rpt-sum-1", now.minus(Duration.ofHours(25)));
        saveConfirmedInquiry("rpt-sum-2", now.minus(Duration.ofHours(2)));
        // IN_PROGRESS(RECOVERY_NEEDED) 1건 (26h 장기)
        saveConfirmedBreakdown("rpt-sum-3", "001-000601", now.minus(Duration.ofHours(26)));
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-sum-3/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":1,"decision":"RECOVERY_NEEDED"}
                                """))
                .andExpect(status().isOk());
        // PENDING 접수 1건 (집계 제외)
        reportRepository.saveAndFlush(Report.createBreakdown(
                "rpt-sum-pending",
                "key-sum-p",
                CITIZEN_1,
                ReportSubType.PEDAL,
                "001-000602",
                "페달 고장입니다.",
                now.minus(Duration.ofHours(30))));

        // 지자체 관리자 → 403 RPT_FORBIDDEN
        mvc.perform(get(CENTRAL_SUMMARY_URL).with(tenantAdmin(UserRole.TENANT_MASTER)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_FORBIDDEN"));

        // 중앙 GENERAL (운영 중에도 허용) → received=2, inProgress=1, longPending=2, 개인정보 없음
        MvcResult summary = mvc.perform(get(CENTRAL_SUMMARY_URL).with(centralGeneral()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.receivedCount").value(2))
                .andExpect(jsonPath("$.data.inProgressCount").value(1))
                .andExpect(jsonPath("$.data.longPendingCount").value(2))
                .andExpect(jsonPath("$.data.countedAt").isNotEmpty())
                .andReturn();

        String body = summary.getResponse().getContentAsString();
        assertThat(body).doesNotContain(CITIZEN_1).doesNotContain("001-000601");
    }

    @Test
    @DisplayName("F-RPT-03 PENDING 결정 대기 중 저장된 최신 공개 답변은 뒤늦은 rental 수락에 덮어써지지 않고, 재확인 check_count가 기록된다")
    void pendingAcceptancePreservesNewerReplyAndTracksCheckCount() throws Exception {
        Instant t0 = FIXED_NOW;
        saveConfirmedReturnIssue("rpt-reply-race", "001-r-race", "001-000701", t0.minus(Duration.ofHours(2)));

        // 1) 1차 결정(답변 A 포함) → 무응답 2회 → 202 PENDING (check_count = 1)
        when(rentalPort.resolveUserReport(
                        eq("rpt-reply-race"),
                        any(),
                        eq(HandlingMethod.RETURN_CORRECTION),
                        eq("001-st-1"),
                        any(),
                        any()))
                .thenReturn(RentalDecisionOutcome.unavailable())
                .thenReturn(RentalDecisionOutcome.unavailable())
                .thenReturn(RentalDecisionOutcome.accepted("FIXED", null));

        MvcResult pendingRes = mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-reply-race/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version":1,
                                  "decision":"CORRECTION",
                                  "handlingMethod":"RETURN_CORRECTION",
                                  "returnStationId":"001-st-1",
                                  "publicReply":"이전 답변 A"
                                }
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.decisionStatus").value("PENDING"))
                .andReturn();
        String decisionId = json.readTree(pendingRes.getResponse().getContentAsString())
                .path("data")
                .path("decisionId")
                .asString();

        Integer checkCountAfter202 = jdbc.sql("SELECT check_count FROM report_decision WHERE decision_id = :decisionId")
                .param("decisionId", decisionId)
                .query(Integer.class)
                .single();
        assertThat(checkCountAfter202).isEqualTo(1);

        // 2) 대기 중 다른 관리자가 최신 공개 답변 B 저장 (version 2 → 3)
        when(clock.instant()).thenReturn(t0.plusSeconds(10));
        mvc.perform(put(ADMIN_REPORTS_URL + "/rpt-reply-race/reply")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":2,"publicReply":"최신 답변 B"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.publicReply").value("최신 답변 B"))
                .andExpect(jsonPath("$.data.replySeq").value(1));

        // 3) 다음 결정 요청으로 기존 PENDING 재확인 → ACCEPTED 확정 (409 RPT_DECISION_ALREADY_ACCEPTED)
        when(clock.instant()).thenReturn(t0.plusSeconds(20));
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-reply-race/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":3,"decision":"NO_ISSUE","publicReply":"반대 결정"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_DECISION_ALREADY_ACCEPTED"));

        // 신고는 CLOSED가 되지만 최신 답변 B가 보존되고 추가 EV-RPT-02는 발행되지 않으며, check_count는 2가 된다
        Report refreshed = reportRepository.findById("rpt-reply-race").orElseThrow();
        assertThat(refreshed.getStatus().name()).isEqualTo("CLOSED");
        assertThat(refreshed.getPublicReply()).isEqualTo("최신 답변 B");
        assertThat(refreshed.getReplySeq()).isEqualTo(1);

        Integer replyEvents = jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-02'")
                .query(Integer.class)
                .single();
        assertThat(replyEvents).isEqualTo(1);

        Integer finalCheckCount = jdbc.sql("SELECT check_count FROM report_decision WHERE decision_id = :decisionId")
                .param("decisionId", decisionId)
                .query(Integer.class)
                .single();
        assertThat(finalCheckCount).isEqualTo(2);
    }

    @Test
    @DisplayName("F-RPT-03·Report ERD 3.1 SITE_CHECK 거절과 NO_ISSUE 선점 시에도 version이 올라 구버전 후속 요청을 409로 막는다")
    void allRentalDecisionsIncrementVersionOnClaim() throws Exception {
        Instant now = FIXED_NOW;
        saveConfirmedLossNotInUse("rpt-ver-site", "001-000801", now.minus(Duration.ofHours(1)));
        saveConfirmedReturnIssue("rpt-ver-noissue", "001-r-ver", "001-000802", now.minus(Duration.ofHours(1)));

        // 1) 분실 신고(v1)에서 SITE_CHECK(NOT_FOUND)가 STATE_MISMATCH로 거절(F-RPT-03 E2) → v2, 상태 RECEIVED 유지
        when(rentalPort.submitSiteCheck(
                        eq("001-000801"), eq("rpt-ver-site"), any(), eq(SiteResult.NOT_FOUND), any(), eq(null)))
                .thenReturn(RentalDecisionOutcome.rejected(
                        "REJECTED", "STATE_MISMATCH", "{\"bike\":{\"usageStatus\":\"IN_USE\"}}"));

        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-ver-site/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version":1,
                                  "decision":"SITE_CHECK",
                                  "siteResult":"NOT_FOUND",
                                  "siteCheckedAt":"2026-12-24T14:00:00+09:00"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.decisionStatus").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectCode").value("STATE_MISMATCH"))
                .andExpect(jsonPath("$.data.status").value("RECEIVED"))
                .andExpect(jsonPath("$.data.version").value(2));

        // 거절 사유를 보지 못한 B가 구버전 v1으로 보낸 RECOVERY_NEEDED → 409 RPT_VERSION_CONFLICT
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-ver-site/decisions")
                        .with(tenantAdmin(UserRole.TENANT_GENERAL))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":1,"decision":"RECOVERY_NEEDED"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_VERSION_CONFLICT"));

        // 상세를 다시 읽어 v2로 보내면 200 OK
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-ver-site/decisions")
                        .with(tenantAdmin(UserRole.TENANT_GENERAL))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":2,"decision":"RECOVERY_NEEDED"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));

        // 2) 이용·반납 신고(v1)에서 NO_ISSUE(CLOSE_ONLY)가 PENDING(202) 선점 → v2
        when(rentalPort.resolveUserReport(
                        eq("rpt-ver-noissue"), any(), eq(HandlingMethod.CLOSE_ONLY), eq(null), eq(null), any()))
                .thenReturn(RentalDecisionOutcome.unavailable());

        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-ver-noissue/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":1,"decision":"NO_ISSUE","publicReply":"이상 없어 종료합니다."}
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.decisionStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.version").value(2));

        // 선점 전 v1으로 보낸 공개 답변 저장 → 409 RPT_VERSION_CONFLICT
        mvc.perform(put(ADMIN_REPORTS_URL + "/rpt-ver-noissue/reply")
                        .with(tenantAdmin(UserRole.TENANT_GENERAL))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":1,"publicReply":"확인 중입니다."}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_VERSION_CONFLICT"));
    }

    @Test
    @DisplayName(
            "F-RPT-03 A2·D-RPT-21·API-RPT-10·11 SITE_CHECK(NO_CHANGE), PENDING 재확인 거절 시 접수 복귀, 종료 뒤 중앙 MASTER 결정·미종결 답변을 검증한다")
    void siteCheckNoChangePendingRecheckRejectAndCentralMasterOpenFlow() throws Exception {
        Instant now = FIXED_NOW;
        saveConfirmedLossNotInUse("rpt-nochange", "001-000901", now.minus(Duration.ofHours(1)));
        saveConfirmedReturnIssue("rpt-recheck-rej", "001-r-recrej", "001-000902", now.minus(Duration.ofHours(1)));
        saveConfirmedBreakdown("rpt-central-open", "001-000903", now.minus(Duration.ofHours(1)));

        // 1) SITE_CHECK(NO_CHANGE) → rental 호출 없이 1-TX 즉시 CLOSED
        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-nochange/decisions")
                        .with(tenantAdmin(UserRole.TENANT_GENERAL))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":1,"decision":"SITE_CHECK","siteResult":"NO_CHANGE","memo":"정상 거치 확인"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.finalDecision").value("SITE_CHECK"))
                .andExpect(jsonPath("$.data.rentalResult").doesNotExist());

        // 2) CORRECTION 202 PENDING 뒤 다음 요청 재확인에서 REJECTED 확정 → D-RPT-21 IN_PROGRESS → RECEIVED 복귀
        when(rentalPort.resolveUserReport(
                        eq("rpt-recheck-rej"),
                        any(),
                        eq(HandlingMethod.RETURN_CORRECTION),
                        eq("001-st-1"),
                        any(),
                        any()))
                .thenReturn(RentalDecisionOutcome.unavailable())
                .thenReturn(RentalDecisionOutcome.unavailable())
                .thenReturn(RentalDecisionOutcome.rejected("REJECTED", "RENTAL_ENDED", null));

        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-recheck-rej/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version":1,
                                  "decision":"CORRECTION",
                                  "handlingMethod":"RETURN_CORRECTION",
                                  "returnStationId":"001-st-1"
                                }
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));

        mvc.perform(post(ADMIN_REPORTS_URL + "/rpt-recheck-rej/decisions")
                        .with(tenantAdmin(UserRole.TENANT_MASTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":2,"decision":"NO_ISSUE","publicReply":"재확인 유도"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_VERSION_CONFLICT"));

        Report reverted = reportRepository.findById("rpt-recheck-rej").orElseThrow();
        assertThat(reverted.getStatus().name()).isEqualTo("RECEIVED");
        assertThat(reverted.getFinalDecision()).isNull();

        // 3) 운영 종료 확정(ENDED) 뒤 중앙 MASTER의 결정(API-RPT-10) 및 미종결 신고 답변 저장(API-RPT-11)
        tenantSnapshotRepository.saveAndFlush(
                TenantSnapshot.create(TenantStatus.ENDED, 10L, now, now, 10L, null, null, null));

        mvc.perform(post(CENTRAL_REPORTS_URL + "/rpt-central-open/decisions")
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":1,"decision":"RECOVERY_NEEDED","memo":"종료 후 중앙 회수 지시"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.data.finalDecision").value("RECOVERY_NEEDED"));

        mvc.perform(get(CENTRAL_REPORTS_URL + "/rpt-central-open").with(centralMaster()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.decisions[0].actorRole").value("CENTRAL_MASTER"));

        mvc.perform(put(CENTRAL_REPORTS_URL + "/rpt-central-open/reply")
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":2,"publicReply":"회수 작업 진행 중입니다."}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.data.changeKind").value("NEW"));
    }
}
