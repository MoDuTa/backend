package com.moduta.rental.regional.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.internal.mapper.InternalReportApiMapperImpl;
import com.moduta.rental.regional.application.report.ApplyBreakdownReport;
import com.moduta.rental.regional.application.report.ApplySiteCheck;
import com.moduta.rental.regional.application.report.dto.ApplyBreakdownReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyBreakdownReportResult;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand.SiteResult;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult.BikeState;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(InternalReportController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalReportApiMapperImpl.class})
class InternalReportControllerTest {

    private static final String BIKE = "/internal/rental/bikes/001-000124";

    /** API 명세서 3.5·3.6의 요청 예시 */
    private static final String BREAKDOWN = """
            {"reportId":"P1","faultType":"BRAKE","reportedAt":"2026-12-19T13:00:00+09:00"}""";

    private static final String NOT_FOUND = """
            {"reportId":"P1","decisionId":"D1","siteResult":"NOT_FOUND","checkedAt":"2026-12-19T11:00:00+09:00"}""";
    private static final String RELOCATED = """
            {"reportId":"P1","decisionId":"D1","siteResult":"RELOCATED","stationId":"001-S2",\
            "checkedAt":"2026-12-19T11:00:00+09:00"}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ApplyBreakdownReport applyBreakdownReport;

    @MockitoBean
    ApplySiteCheck applySiteCheck;

    @Test
    @DisplayName("API-RNT-32 고장 신고를 기능에 넘기고 점검을 요청했다고 지정 순번과 함께 답한다")
    void appliesBreakdownReport() throws Exception {
        when(applyBreakdownReport.execute(any())).thenReturn(new ApplyBreakdownReportResult("P1", null, 3L));

        assertBody(send("/breakdown-reports", BREAKDOWN), """
                {"data":{"reportId":"P1","result":"INSPECTION_REQUESTED","rejectCode":null,"isFinal":true,"setSeq":3}}
                """);

        ArgumentCaptor<ApplyBreakdownReportCommand> command = ArgumentCaptor.captor();
        verify(applyBreakdownReport).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .withEqualsForType(OffsetDateTime::isEqual, OffsetDateTime.class)
                .isEqualTo(ApplyBreakdownReportCommand.builder()
                        .bikeNo("001-000124")
                        .reportId("P1")
                        .faultType("BRAKE")
                        .reportedAt(OffsetDateTime.parse("2026-12-19T13:00:00+09:00"))
                        .build());
    }

    @Test
    @DisplayName("API-RNT-32 등록되지 않은 자전거면 거절을 확정한 결과로 답한다")
    void rejectsBreakdownReport() throws Exception {
        when(applyBreakdownReport.execute(any()))
                .thenReturn(new ApplyBreakdownReportResult("P1", RejectCode.BIKE_NOT_REGISTERED, null));

        assertBody(send("/breakdown-reports", BREAKDOWN), """
                {"data":{"reportId":"P1","result":"REJECTED","rejectCode":"BIKE_NOT_REGISTERED","isFinal":true,
                 "setSeq":null}}
                """);
    }

    @Test
    @DisplayName("API-RNT-33 미발견을 기능에 넘기고 명세의 예시대로 답한다")
    void appliesNotFound() throws Exception {
        when(applySiteCheck.execute(any()))
                .thenReturn(new ApplySiteCheckResult(
                        "D1",
                        SiteResult.NOT_FOUND,
                        null,
                        new BikeState(
                                "001-000124",
                                UsageStatus.UNRECOVERED,
                                "LOST",
                                null,
                                OffsetDateTime.parse("2026-12-19T02:05:00Z"))));

        assertBody(send("/site-checks", NOT_FOUND), """
                {"data":{"decisionId":"D1","result":"LOST_SET","rejectCode":null,"isFinal":true,
                 "bike":{"bikeNo":"001-000124","usageStatus":"UNRECOVERED","unrecoveredReason":"LOST",
                  "currentStationId":null,"changedAt":"2026-12-19T11:05:00+09:00"}}}
                """);
    }

    @Test
    @DisplayName("API-RNT-33 위치 정정을 대여소와 함께 기능에 넘기고 바꾼 대여소를 답한다")
    void appliesRelocation() throws Exception {
        when(applySiteCheck.execute(any()))
                .thenReturn(new ApplySiteCheckResult(
                        "D1",
                        SiteResult.RELOCATED,
                        null,
                        new BikeState(
                                "001-000124",
                                UsageStatus.IDLE,
                                null,
                                "001-S2",
                                OffsetDateTime.parse("2026-12-19T02:05:00Z"))));

        assertBody(send("/site-checks", RELOCATED), """
                {"data":{"decisionId":"D1","result":"RELOCATED","rejectCode":null,"isFinal":true,
                 "bike":{"bikeNo":"001-000124","usageStatus":"IDLE","unrecoveredReason":null,
                  "currentStationId":"001-S2","changedAt":"2026-12-19T11:05:00+09:00"}}}
                """);

        ArgumentCaptor<ApplySiteCheckCommand> command = ArgumentCaptor.captor();
        verify(applySiteCheck).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .withEqualsForType(OffsetDateTime::isEqual, OffsetDateTime.class)
                .isEqualTo(ApplySiteCheckCommand.builder()
                        .bikeNo("001-000124")
                        .reportId("P1")
                        .decisionId("D1")
                        .siteResult(SiteResult.RELOCATED)
                        .stationId("001-S2")
                        .checkedAt(OffsetDateTime.parse("2026-12-19T11:00:00+09:00"))
                        .build());
    }

    @Test
    @DisplayName("API-RNT-33 다른 지자체 자전거면 현재 상태를 비워 거절로 답한다")
    void rejectsSiteCheck() throws Exception {
        when(applySiteCheck.execute(any()))
                .thenReturn(new ApplySiteCheckResult("D1", SiteResult.NOT_FOUND, RejectCode.OTHER_TENANT, null));

        assertBody(send("/site-checks", NOT_FOUND), """
                {"data":{"decisionId":"D1","result":"REJECTED","rejectCode":"OTHER_TENANT","isFinal":true,"bike":null}}
                """);
    }

    @Test
    @DisplayName("API-RNT-32·33 다른 지역의 자전거면 403, 같은 번호인데 내용이 다르면 409다")
    void answersErrors() throws Exception {
        when(applyBreakdownReport.execute(any())).thenThrow(new BusinessException(RentalErrorCode.RNT_TENANT_MISMATCH));
        when(applySiteCheck.execute(any())).thenThrow(new BusinessException(RentalErrorCode.RNT_REQUEST_CONFLICT));

        send("/breakdown-reports", BREAKDOWN)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_TENANT_MISMATCH"));
        send("/site-checks", NOT_FOUND)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RNT_REQUEST_CONFLICT"));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"reportId\":\"P1\",|''",
                "\"P1\"|\" \"",
                "\"P1\"|\"12345678901234567890123456789012345678901\"",
                "\"faultType\":\"BRAKE\",|''",
                "\"BRAKE\"|\"1234567890123456789012345678901\"",
                "2026-12-19T13:00:00+09:00|2026-12-19 13:00"
            })
    @DisplayName("API-RNT-32 값이 빠지거나 길이와 형식이 틀리면 400이다")
    void rejectsInvalidBreakdown(String from, String to) throws Exception {
        assertThat(BREAKDOWN).contains(from);

        assertInvalid(send("/breakdown-reports", BREAKDOWN.replace(from, to)));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"stationId\":\"001-S2\",|''",
                "\"001-S2\"|null",
                "\"001-S2\"|\"\\u3000\"",
                "\"decisionId\":\"D1\",|''",
                "\"reportId\":\"P1\",|''",
                "\"siteResult\":\"RELOCATED\",|''",
                "\"RELOCATED\"|\"FOUND\"",
                "2026-12-19T11:00:00+09:00|2026-12-19 11:00"
            })
    @DisplayName("API-RNT-33 값이 빠지거나 형식이 틀리면 400이다. 위치 정정에는 대여소가 있어야 한다")
    void rejectsInvalidSiteCheck(String from, String to) throws Exception {
        assertThat(RELOCATED).contains(from);

        assertInvalid(send("/site-checks", RELOCATED.replace(from, to)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/breakdown-reports", "/site-checks"})
    @DisplayName("API-RNT-32·33 자전거 번호의 형식이 틀리면 400이고, report가 아닌 서비스의 호출은 403이다")
    void rejectsPathAndCaller(String path) throws Exception {
        String body = path.equals("/site-checks") ? NOT_FOUND : BREAKDOWN;

        assertInvalid(mvc.perform(post("/internal/rental/bikes/001-12" + path)
                .with(TrustedRequests.fromService(ServiceModule.REPORT, TestNumbers.SEOUL))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)));
        mvc.perform(post(BIKE + path)
                        .with(TrustedRequests.fromService(ServiceModule.FIELD_OPS, TestNumbers.SEOUL))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
        verifyNoInteractions(applyBreakdownReport, applySiteCheck);
    }

    private ResultActions send(String path, String body) throws Exception {
        return mvc.perform(post(BIKE + path)
                .with(TrustedRequests.fromService(ServiceModule.REPORT, TestNumbers.SEOUL))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static void assertBody(ResultActions response, String body) throws Exception {
        response.andExpect(status().isOk()).andExpect(content().json(body, JsonCompareMode.STRICT));
    }

    private void assertInvalid(ResultActions response) throws Exception {
        response.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(applyBreakdownReport, applySiteCheck);
    }
}
