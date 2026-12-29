package com.moduta.report.api.me;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import com.moduta.report.application.port.RentalPort.RentalIntakeOutcome;
import com.moduta.report.domain.closure.ClosureEvent;
import com.moduta.report.domain.closure.ClosureEventRepository;
import com.moduta.report.domain.closure.UnrecoveredChange;
import com.moduta.report.domain.closure.UnrecoveredChangeRepository;
import com.moduta.report.domain.copy.TenantSnapshot;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportSubType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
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
class MeReportIntegrationTest {

    private static final String REPORTS_URL = "/me/report/reports";
    private static final String USER_1 = "0193d4e7-1da0-7fa4-a501-000000000011";
    private static final String USER_2 = "0193d4e7-1da0-7fa4-a501-000000000022";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    ReportRepository reportRepository;

    @Autowired
    ClosureEventRepository closureEventRepository;

    @Autowired
    UnrecoveredChangeRepository unrecoveredChangeRepository;

    @Autowired
    TenantSnapshotRepository tenantSnapshotRepository;

    @MockitoBean
    RentalPort rentalPort;

    private static TrustedRequests citizen(String userId, String sessionType) {
        TrustedRequests req =
                TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL).user(UserRole.CITIZEN, userId);
        if (sessionType != null) {
            req.header(ModutaHeaders.SESSION_TYPE, sessionType);
        }
        return req;
    }

    @Test
    @DisplayName("F-RPT-01 A3 기타 문의는 rental 호출 없이 201로 확정되고, 같은 Idempotency-Key 재전송은 200으로 멱등 응답한다")
    void inquiryCreatesAndReplaysIdempotently() throws Exception {
        String body = """
                {"reportType":"INQUIRY","content":"대여소 주변에 방치된 자전거가 있습니다."}
                """;

        MvcResult created = mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-inq-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.reportType").value("INQUIRY"))
                .andExpect(jsonPath("$.data.status").value("RECEIVED"))
                .andExpect(jsonPath("$.data.intakeStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.isTheftHold").value(false))
                .andReturn();

        String reportId = json.readTree(created.getResponse().getContentAsString())
                .path("data")
                .path("reportId")
                .asString();

        // 같은 키 재전송 → 200 OK, 같은 reportId, 알림 1건 유지
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-inq-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reportId").value(reportId));

        // 같은 키 다른 유형 → 409 RPT_REQUEST_KEY_CONFLICT
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-inq-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"LOSS","bikeNo":"001-000123","content":"비이용 중 분실 제보입니다."}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_REQUEST_KEY_CONFLICT"));

        Integer outboxCount = jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-01'")
                .query(Integer.class)
                .single();
        assertThat(outboxCount).isEqualTo(1);

        String payloadText = jdbc.sql("SELECT payload::text FROM outbox_event WHERE event_type = 'EV-RPT-01'")
                .query(String.class)
                .single();
        JsonNode payload = json.readTree(payloadText);
        assertThat(payload.path("alertType").asString()).isEqualTo("RPT_NEW_REPORT");
        assertThat(payload.path("targetRoles")).hasSize(2);
        assertThat(payload.toString()).doesNotContain(USER_1);
        assertThat(payload.toString()).doesNotContain("방치된 자전거");
    }

    @Test
    @DisplayName("F-RPT-01 D-RPT-19 운영 종료 확정(ENDED) 뒤 접수된 신고의 EV-RPT-01은 CENTRAL_MASTER에게만 발송된다")
    void newReportAlertTargetsCentralMasterWhenTenantEnded() throws Exception {
        Instant now = Instant.parse("2026-12-24T01:00:00Z");
        tenantSnapshotRepository.saveAndFlush(
                TenantSnapshot.create(TenantStatus.ENDED, 5L, now, now, 5L, null, null, null));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-ended-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"INQUIRY","content":"운영 종료 후 접수된 문의입니다."}
                                """))
                .andExpect(status().isCreated());

        String payloadText = jdbc.sql("SELECT payload::text FROM outbox_event WHERE event_type = 'EV-RPT-01'")
                .query(String.class)
                .single();
        JsonNode roles = json.readTree(payloadText).path("targetRoles");
        assertThat(roles).hasSize(1);
        assertThat(roles.get(0).asString()).isEqualTo("CENTRAL_MASTER");
    }

    @Test
    @DisplayName("F-RPT-01 E1 탈퇴 처리 중(PROCESSING_RESTRICTED) 세션은 반납 확인 실패만 허용하고 나머지는 403 거절한다")
    void withdrawingSessionOnlyAllowsReturnIssue() throws Exception {
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, null).idempotencyKey("key-sess-null"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"INQUIRY","content":"세션 헤더가 없는 요청입니다."}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_SESSION_TYPE_INVALID"));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "PROCESSING_RESTRICTED").idempotencyKey("key-wd-inq"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"INQUIRY","content":"탈퇴 처리 중 기타 문의 시도입니다."}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_WITHDRAWING_NOT_ALLOWED"));

        when(rentalPort.reportReturnFailure(
                        any(), eq(USER_1), any(), eq("001-rental-10"), any(), any(), any(), any(), any()))
                .thenReturn(RentalIntakeOutcome.confirmed("THEFT_HOLD", "001-000123", true, true));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "PROCESSING_RESTRICTED").idempotencyKey("key-wd-ret"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reportType":"USAGE_RETURN",
                                  "subType":"RETURN_ISSUE",
                                  "rentalId":"001-rental-10",
                                  "locationLat":37.5665,
                                  "locationLng":126.978
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.intakeStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.isTheftHold").value(true))
                .andExpect(jsonPath("$.data.bikeNo").value("001-000123"));
    }

    @Test
    @DisplayName("F-RPT-01 E4 rental 무응답 시 1회 재시도 후 202 PENDING을 답하고, 재요청에서 미등록 거절 확정 시 EV-RPT-04(INBOX_PUSH)를 발행한다")
    void pendingGuidedThenLateUnregisteredRejectionPublishesCloseNotice() throws Exception {
        when(rentalPort.reportBreakdown(eq("001-999999"), any(), eq(ReportSubType.OTHER), any()))
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.rejected("REJECTED", "BIKE_NOT_REGISTERED", null));

        String body = """
                {"reportType":"BREAKDOWN","subType":"OTHER","bikeNo":"001-999999","content":"안장이 파손되어 있습니다."}
                """;

        // 1차 요청: 무응답 + 즉시 재시도 무응답 → 202 PENDING
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-bd-pending"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.intakeStatus").value("PENDING"));

        verify(rentalPort, times(2)).reportBreakdown(eq("001-999999"), any(), eq(ReportSubType.OTHER), any());

        // 2차 재요청(같은 키): 미등록 자전거 거절 확정 → 404 RPT_BIKE_NOT_REGISTERED + EV-RPT-04(INBOX_PUSH)
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-bd-pending"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RPT_BIKE_NOT_REGISTERED"));

        String closePayload = jdbc.sql("SELECT payload::text FROM outbox_event WHERE event_type = 'EV-RPT-04'")
                .query(String.class)
                .single();
        JsonNode params = json.readTree(closePayload).path("params");
        assertThat(params.path("closeReason").asString()).isEqualTo("UNREGISTERED_BIKE");
        assertThat(params.path("channel").asString()).isEqualTo("INBOX_PUSH");
    }

    @Test
    @DisplayName("F-RPT-01 E1·E3 타 지자체 번호는 400, 같은 자전거 미종결 고장 중복은 409 RPT_DUPLICATE_REPORT를 답한다")
    void rejectsTenantMismatchAndDuplicateBikeBreakdown() throws Exception {
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-other-tenant"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"BREAKDOWN","subType":"BRAKE","bikeNo":"002-000123","content":"다른 지역 자전거입니다."}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_TENANT_MISMATCH"));

        when(rentalPort.reportBreakdown(eq("001-000555"), any(), eq(ReportSubType.BRAKE), any()))
                .thenReturn(RentalIntakeOutcome.confirmed("INSPECTION_REQUESTED", "001-000555", false, false));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-bd-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"BREAKDOWN","subType":"BRAKE","bikeNo":"001-000555","content":"브레이크가 안 잡힙니다."}
                                """))
                .andExpect(status().isCreated());

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_2, "NORMAL").idempotencyKey("key-bd-2"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"BREAKDOWN","subType":"BRAKE","bikeNo":"001-000555","content":"같은 자전거 중복 고장 신고."}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_DUPLICATE_REPORT"));
    }

    @Test
    @DisplayName("F-RPT-01 동시성 같은 Idempotency-Key로 두 요청이 동시에 와도 신고와 EV-RPT-01은 한 건만 남는다")
    void concurrentDuplicateIdempotencyKeyCreatesSingleReport() throws Exception {
        String body = """
                {"reportType":"INQUIRY","content":"동시에 들어온 같은 기타 문의입니다."}
                """;

        List<ConcurrentCalls.Outcome<Integer>> outcomes = ConcurrentCalls.twice(() -> mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-concurrent-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn()
                .getResponse()
                .getStatus());

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        List<Integer> statuses =
                outcomes.stream().map(ConcurrentCalls.Outcome::value).toList();

        assertThat(statuses).containsExactlyInAnyOrder(201, 200);
        assertThat(reportRepository.count()).isEqualTo(1);
        Integer outboxCount = jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-01'")
                .query(Integer.class)
                .single();
        assertThat(outboxCount).isEqualTo(1);
    }

    @Test
    @DisplayName("F-RPT-04 API-RPT-02·03 본인 신고만 커서 페이지로 조회하고 타인 신고는 404 RPT_REPORT_NOT_FOUND로 차단한다")
    void listsOwnReportsWithCursorAndBlocksOtherUserDetail() throws Exception {
        MvcResult first = mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-my-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"INQUIRY","content":"첫 번째 본인 문의 내용입니다."}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        String firstId = json.readTree(first.getResponse().getContentAsString())
                .path("data")
                .path("reportId")
                .asString();

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-my-2"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"LOSS","bikeNo":"001-000777","content":"두 번째 본인 비이용 중 분실."}
                                """))
                .andExpect(status().isCreated());

        // 타인 신고 1건 추가
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_2, "NORMAL").idempotencyKey("key-other-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"INQUIRY","content":"다른 시민의 신고 내용입니다."}
                                """))
                .andExpect(status().isCreated());

        // 1페이지(size=1) 조회 → nextCursor 존재
        MvcResult page1 = mvc.perform(
                        get(REPORTS_URL).with(citizen(USER_1, "NORMAL")).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.page.size").value(1))
                .andExpect(jsonPath("$.page.nextCursor").isNotEmpty())
                .andReturn();

        String nextCursor = json.readTree(page1.getResponse().getContentAsString())
                .path("page")
                .path("nextCursor")
                .asString();

        // 2페이지 조회 → 마지막 페이지(nextCursor == null)
        mvc.perform(get(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL"))
                        .param("size", "1")
                        .param("cursor", nextCursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].reportId").value(firstId))
                .andExpect(jsonPath("$.page.nextCursor").doesNotExist());

        // 본인 상세 조회 → 200 OK
        mvc.perform(get(REPORTS_URL + "/" + firstId).with(citizen(USER_1, "NORMAL")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reportId").value(firstId))
                .andExpect(jsonPath("$.data.content").value("첫 번째 본인 문의 내용입니다."))
                .andExpect(jsonPath("$.data.isCorrectionPending").value(false));

        // 타인이 상세 조회 → 404 RPT_REPORT_NOT_FOUND
        mvc.perform(get(REPORTS_URL + "/" + firstId).with(citizen(USER_2, "NORMAL")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RPT_REPORT_NOT_FOUND"));

        // 잘못된 size / 잘못된 cursor → 400 RPT_INVALID_INPUT
        mvc.perform(get(REPORTS_URL).with(citizen(USER_1, "NORMAL")).param("size", "51"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_INVALID_INPUT"));
        mvc.perform(get(REPORTS_URL).with(citizen(USER_1, "NORMAL")).param("cursor", "invalid-cursor"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_INVALID_INPUT"));
    }

    @Test
    @DisplayName(
            "F-RPT-01 E1·E2·E3·E4 입력 누락·형식 오류, NOT_OWNER, RENTAL_ENDED, ALREADY_PENDING, 즉시 미등록 거절(EV-RPT-04 미발행)을 검증한다")
    void validatesMissingContentFormatErrorsAndRentalRejections() throws Exception {
        // E1: 필수 content 누락 → 400 RPT_INVALID_INPUT (500 NPE 아님)
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-err-content"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"INQUIRY"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_INVALID_INPUT"));

        // E1: 자전거 번호 형식 오류("ABC") → 400 RPT_INVALID_INPUT (RPT_TENANT_MISMATCH 아님)
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-err-bikeno"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"BREAKDOWN","subType":"BRAKE","bikeNo":"ABC","content":"자전거 번호 형식 오류."}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_INVALID_INPUT"));

        // E1: NOT_OWNER → 403 RPT_REPORTER_MISMATCH
        when(rentalPort.reportTheft(any(), eq("001-rental-not-owner"), eq(USER_1), any()))
                .thenReturn(RentalIntakeOutcome.rejected("REJECTED", "NOT_OWNER", null));
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-err-owner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"LOSS","rentalId":"001-rental-not-owner","content":"타인 대여 도난 신고."}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_REPORTER_MISMATCH"));

        // E2: RENTAL_ENDED → 409 RPT_NO_REPORTABLE_RENTAL (본인 목록에서도 제외)
        when(rentalPort.reportTheft(any(), eq("001-rental-ended"), eq(USER_1), any()))
                .thenReturn(RentalIntakeOutcome.rejected("REJECTED", "RENTAL_ENDED", null));
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-err-ended"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"LOSS","rentalId":"001-rental-ended","content":"이미 종료된 대여 신고."}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_NO_REPORTABLE_RENTAL"));

        // E3: rental ALREADY_PENDING → 409 RPT_DUPLICATE_REPORT
        when(rentalPort.reportUnlockFailure(
                        any(), eq(USER_1), any(), any(), eq("001-req-dup"), any(), any(), any(), any()))
                .thenReturn(RentalIntakeOutcome.rejected("ALREADY_PENDING", "ALREADY_PENDING", null));
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-err-already"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"USAGE_RETURN","subType":"UNLOCK_FAIL","unlockTarget":"RENT_REQUEST","rentRequestId":"001-req-dup"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_DUPLICATE_REPORT"));

        // E4: 202 안내 없이 요청 안에서 즉시 BIKE_NOT_REGISTERED 거절 → 404 RPT_BIKE_NOT_REGISTERED + EV-RPT-04 미발행 + 본인 목록에는 노출
        when(rentalPort.reportBreakdown(eq("001-888888"), any(), eq(ReportSubType.LOCK), any()))
                .thenReturn(RentalIntakeOutcome.rejected("REJECTED", "BIKE_NOT_REGISTERED", null));
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-err-unreg-now"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"BREAKDOWN","subType":"LOCK","bikeNo":"001-888888","content":"잠금장치가 고장났습니다."}
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RPT_BIKE_NOT_REGISTERED"));

        Integer closeNoticeCount = jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-04'")
                .query(Integer.class)
                .single();
        assertThat(closeNoticeCount).isZero();

        // F-RPT-04: INTAKE_REJECTED 3건은 제외되고 UNREGISTERED_BIKE 1건만 본인 목록에 노출된다
        mvc.perform(get(REPORTS_URL).with(citizen(USER_1, "NORMAL")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].closeReason").value("UNREGISTERED_BIKE"));
    }

    @Test
    @DisplayName("F-RPT-01 A1·A2 잠금 해제 실패(RENT_REQUEST)와 이용 중 분실 신고가 정상 확정되고 같은 대여 중복은 409로 막는다")
    void unlockFailAndLossInUseConfirmAndRejectSameRentalDuplicate() throws Exception {
        when(rentalPort.reportUnlockFailure(
                        any(), eq(USER_1), any(), any(), eq("001-req-100"), any(), any(), any(), any()))
                .thenReturn(RentalIntakeOutcome.confirmed("SLOT_RELEASED", "001-000100", false, false));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-unlock-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"USAGE_RETURN","subType":"UNLOCK_FAIL","unlockTarget":"RENT_REQUEST","rentRequestId":"001-req-100"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.intakeResult").value("SLOT_RELEASED"))
                .andExpect(jsonPath("$.data.bikeNo").value("001-000100"));

        when(rentalPort.reportTheft(any(), eq("001-rental-200"), eq(USER_1), any()))
                .thenReturn(RentalIntakeOutcome.confirmed("ENDED", "001-000200", false, true));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-loss-use-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"LOSS","rentalId":"001-rental-200","content":"이용 중 자전거를 도난당했습니다."}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.intakeResult").value("ENDED"))
                .andExpect(jsonPath("$.data.bikeNo").value("001-000200"));

        // 같은 시민·같은 대여·같은 유형(LOSS) 새 요청 고유값 → uq_report_rental → 409 RPT_DUPLICATE_REPORT
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-loss-use-2"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reportType":"LOSS","rentalId":"001-rental-200","content":"같은 대여 중복 도난 신고."}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RPT_DUPLICATE_REPORT"));
    }

    @Test
    @DisplayName("F-RPT-01 E4 202 뒤 같은 키 재요청 시 첫 호출과 동일한 시각·좌표로 rental을 부르고 201로 확정한다")
    void retryAfter202SendsIdenticalReportedAtAndCoordinatesAndConfirms() throws Exception {
        when(rentalPort.reportReturnFailure(
                        any(), eq(USER_1), any(), eq("001-rental-retry"), any(), any(), any(), any(), any()))
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.confirmed("THEFT_HOLD", "001-000321", true, true));

        String body = """
                {
                  "reportType":"USAGE_RETURN",
                  "subType":"RETURN_ISSUE",
                  "rentalId":"001-rental-retry",
                  "locationLat":37.56653912345678,
                  "locationLng":126.9780123456789
                }
                """;

        // 1차 요청: 무응답 2회 → 202 PENDING
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-retry-precision"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.intakeStatus").value("PENDING"));

        // 2차 재요청(같은 키): DB에서 읽은 PENDING으로 rental 재호출 → 201 CONFIRMED + EV-RPT-01
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-retry-precision"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.intakeStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.isTheftHold").value(true));

        ArgumentCaptor<Instant> reportedAtCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<BigDecimal> latCaptor = ArgumentCaptor.forClass(BigDecimal.class);
        ArgumentCaptor<BigDecimal> lngCaptor = ArgumentCaptor.forClass(BigDecimal.class);
        verify(rentalPort, times(3))
                .reportReturnFailure(
                        any(),
                        eq(USER_1),
                        reportedAtCaptor.capture(),
                        eq("001-rental-retry"),
                        latCaptor.capture(),
                        lngCaptor.capture(),
                        any(),
                        any(),
                        any());

        // 첫 호출(메모리)과 3번째 호출(DB 재조회)의 시각·좌표가 정확히 일치해야 한다
        assertThat(reportedAtCaptor.getAllValues().get(2))
                .isEqualTo(reportedAtCaptor.getAllValues().get(0));
        assertThat(latCaptor.getAllValues().get(2))
                .isEqualTo(latCaptor.getAllValues().get(0))
                .isEqualTo(new BigDecimal("37.5665391"));
        assertThat(lngCaptor.getAllValues().get(2))
                .isEqualTo(lngCaptor.getAllValues().get(0))
                .isEqualTo(new BigDecimal("126.9780123"));

        Integer newReportEventCount = jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-01'")
                .query(Integer.class)
                .single();
        assertThat(newReportEventCount).isEqualTo(1);
    }

    @Test
    @DisplayName("Report ERD 3.6 늦은 접수 확정 시 INTAKE_DONE(>=), LONG_UNRECOVERED(>), BREAKDOWN_CLEARED(>) 경계 시각을 정확히 판정한다")
    void lateConfirmationAppliesClosureEventBoundaryTimes() throws Exception {
        // 1) INTAKE_DONE: basisAt == receivedAt(같은 시각 포함) → 즉시 CLOSED + EV-RPT-04(INBOX)
        when(rentalPort.reportBreakdown(eq("001-000601"), any(), eq(ReportSubType.BRAKE), any()))
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.confirmed("INSPECTION_REQUESTED", "001-000601", false, false));

        String intakeBody = """
                {"reportType":"BREAKDOWN","subType":"BRAKE","bikeNo":"001-000601","content":"브레이크가 고장났습니다."}
                """;
        MvcResult intakePending = mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-close-intake"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(intakeBody))
                .andExpect(status().isAccepted())
                .andReturn();
        String intakeReportId = json.readTree(intakePending.getResponse().getContentAsString())
                .path("data")
                .path("reportId")
                .asString();
        Instant intakeReceivedAt =
                reportRepository.findById(intakeReportId).orElseThrow().getReceivedAt();
        closureEventRepository.saveAndFlush(ClosureEvent.forIntakeDone(
                "001-000601", intakeReceivedAt, "intake-601", "center-1", UUID.randomUUID()));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-close-intake"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(intakeBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));

        // 2) LONG_UNRECOVERED: basisAt == receivedAt(같은 시각 제외) → RECEIVED 유지
        when(rentalPort.reportBreakdown(eq("001-000602"), any(), eq(ReportSubType.PEDAL), any()))
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.confirmed("INSPECTION_REQUESTED", "001-000602", false, false));

        String unrecSameBody = """
                {"reportType":"BREAKDOWN","subType":"PEDAL","bikeNo":"001-000602","content":"페달이 고장났습니다."}
                """;
        MvcResult unrecSamePending = mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-close-unrec-same"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unrecSameBody))
                .andExpect(status().isAccepted())
                .andReturn();
        String unrecSameId = json.readTree(unrecSamePending.getResponse().getContentAsString())
                .path("data")
                .path("reportId")
                .asString();
        Instant unrecSameReceivedAt =
                reportRepository.findById(unrecSameId).orElseThrow().getReceivedAt();
        unrecoveredChangeRepository.saveAndFlush(UnrecoveredChange.create("001-000602", 1L, true, unrecSameReceivedAt));
        closureEventRepository.saveAndFlush(
                ClosureEvent.forLongUnrecovered("001-000602", unrecSameReceivedAt, 1L, UUID.randomUUID()));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-close-unrec-same"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unrecSameBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("RECEIVED"));

        // 2-b) LONG_UNRECOVERED: basisAt > receivedAt → 즉시 CLOSED + EV-RPT-04(INBOX)
        when(rentalPort.reportBreakdown(eq("001-000604"), any(), eq(ReportSubType.PEDAL), any()))
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.confirmed("INSPECTION_REQUESTED", "001-000604", false, false));

        String unrecAfterBody = """
                {"reportType":"BREAKDOWN","subType":"PEDAL","bikeNo":"001-000604","content":"페달이 고장났습니다."}
                """;
        MvcResult unrecAfterPending = mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-close-unrec-after"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unrecAfterBody))
                .andExpect(status().isAccepted())
                .andReturn();
        String unrecAfterId = json.readTree(unrecAfterPending.getResponse().getContentAsString())
                .path("data")
                .path("reportId")
                .asString();
        Instant unrecAfterReceivedAt =
                reportRepository.findById(unrecAfterId).orElseThrow().getReceivedAt();
        unrecoveredChangeRepository.saveAndFlush(
                UnrecoveredChange.create("001-000604", 1L, true, unrecAfterReceivedAt.plusSeconds(1)));
        closureEventRepository.saveAndFlush(ClosureEvent.forLongUnrecovered(
                "001-000604", unrecAfterReceivedAt.plusSeconds(1), 1L, UUID.randomUUID()));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-close-unrec-after"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unrecAfterBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));

        // 3) BREAKDOWN_CLEARED: basisAt == receivedAt(제외) → RECEIVED 유지
        when(rentalPort.reportBreakdown(eq("001-000605"), any(), eq(ReportSubType.LOCK), any()))
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.confirmed("INSPECTION_REQUESTED", "001-000605", false, false));

        String clearedSameBody = """
                {"reportType":"BREAKDOWN","subType":"LOCK","bikeNo":"001-000605","content":"잠금장치가 고장났습니다."}
                """;
        MvcResult clearedSamePending = mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-close-cleared-same"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(clearedSameBody))
                .andExpect(status().isAccepted())
                .andReturn();
        String clearedSameId = json.readTree(clearedSamePending.getResponse().getContentAsString())
                .path("data")
                .path("reportId")
                .asString();
        Instant clearedSameReceivedAt =
                reportRepository.findById(clearedSameId).orElseThrow().getReceivedAt();
        closureEventRepository.saveAndFlush(
                ClosureEvent.forBreakdownCleared("001-000605", clearedSameReceivedAt, UUID.randomUUID()));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-close-cleared-same"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(clearedSameBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("RECEIVED"));

        // 3-b) BREAKDOWN_CLEARED: basisAt > receivedAt(닫힘 + EV-RPT-04 INBOX)
        when(rentalPort.reportBreakdown(eq("001-000603"), any(), eq(ReportSubType.LOCK), any()))
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.unavailable())
                .thenReturn(RentalIntakeOutcome.confirmed("INSPECTION_REQUESTED", "001-000603", false, false));

        String clearedBody = """
                {"reportType":"BREAKDOWN","subType":"LOCK","bikeNo":"001-000603","content":"잠금장치가 고장났습니다."}
                """;
        MvcResult clearedPending = mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-close-cleared"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(clearedBody))
                .andExpect(status().isAccepted())
                .andReturn();
        String clearedId = json.readTree(clearedPending.getResponse().getContentAsString())
                .path("data")
                .path("reportId")
                .asString();
        Instant clearedReceivedAt =
                reportRepository.findById(clearedId).orElseThrow().getReceivedAt();
        closureEventRepository.saveAndFlush(
                ClosureEvent.forBreakdownCleared("001-000603", clearedReceivedAt.plusSeconds(1), UUID.randomUUID()));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-close-cleared"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(clearedBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));

        // EV-RPT-04는 INTAKE_DONE 1건 + LONG_UNRECOVERED 1건 + BREAKDOWN_CLEARED 1건 = 총 3건(모두 INBOX)
        Integer inboxCloseCount = jdbc.sql(
                        "SELECT count(*) FROM outbox_event WHERE event_type = 'EV-RPT-04' AND payload->'params'->>'channel' = 'INBOX'")
                .query(Integer.class)
                .single();
        assertThat(inboxCloseCount).isEqualTo(3);
    }

    @Test
    @DisplayName("F-RPT-01 E1 반납 확인 실패 신고의 잠근 대여소 번호(lockedStationId) 지자체·형식 검증을 확인한다")
    void validatesLockedStationIdTenantPrefixAndFormatOnReturnIssue() throws Exception {
        // E1: 다른 지자체 lockedStationId → 400 RPT_TENANT_MISMATCH
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-locked-station-mismatch"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reportType":"USAGE_RETURN",
                                  "subType":"RETURN_ISSUE",
                                  "rentalId":"001-rental-locked-1",
                                  "locationLat":37.5665,
                                  "locationLng":126.978,
                                  "lockedStationId":"002-0193d4e7-1da0-7fa4-a501-f4c7b1632020"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_TENANT_MISMATCH"));

        // E1: 형식 오류 lockedStationId → 400 RPT_INVALID_INPUT
        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-locked-station-invalid"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reportType":"USAGE_RETURN",
                                  "subType":"RETURN_ISSUE",
                                  "rentalId":"001-rental-locked-2",
                                  "locationLat":37.5665,
                                  "locationLng":126.978,
                                  "lockedStationId":"INVALID-STATION"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_INVALID_INPUT"));

        // 정상: 같은 지자체 lockedStationId → 201 Created
        when(rentalPort.reportReturnFailure(
                        any(),
                        eq(USER_1),
                        any(),
                        eq("001-rental-locked-3"),
                        any(),
                        any(),
                        eq("001-0193d4e7-1da0-7fa4-a501-f4c7b1632020"),
                        any(),
                        any()))
                .thenReturn(RentalIntakeOutcome.confirmed("THEFT_HOLD", "001-000777", true, true));

        mvc.perform(post(REPORTS_URL)
                        .with(citizen(USER_1, "NORMAL").idempotencyKey("key-locked-station-ok"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reportType":"USAGE_RETURN",
                                  "subType":"RETURN_ISSUE",
                                  "rentalId":"001-rental-locked-3",
                                  "locationLat":37.5665,
                                  "locationLng":126.978,
                                  "lockedStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632020"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.intakeStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.bikeNo").value("001-000777"));
    }
}
