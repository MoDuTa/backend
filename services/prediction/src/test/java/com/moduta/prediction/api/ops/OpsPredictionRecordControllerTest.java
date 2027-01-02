package com.moduta.prediction.api.ops;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.prediction.api.ops.mapper.OpsPredictionRecordApiMapperImpl;
import com.moduta.prediction.application.query.GetForecastErrors;
import com.moduta.prediction.application.query.ListRefreshRuns;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult.Coverage;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult.Daily;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult.Summary;
import com.moduta.prediction.application.query.dto.ListRefreshRunsResult;
import com.moduta.prediction.application.query.dto.RefreshRunResult;
import com.moduta.prediction.config.PredictionConfig;
import com.moduta.prediction.domain.PredictionErrorCode;
import com.moduta.prediction.domain.QueryPeriod;
import com.moduta.prediction.domain.forecast.ForecastFilter;
import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.RefreshCall;
import com.moduta.prediction.domain.refresh.RefreshRun;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** API-PRD-05·06 */
@WebMvcTest(OpsPredictionRecordController.class)
@ActiveProfiles("test")
@Import({PredictionConfig.class, OpsPredictionRecordApiMapperImpl.class})
class OpsPredictionRecordControllerTest {

    private static final String ROOT = "0193d4e7-1da0-7fa4-a501-f4c7b1632060";
    private static final String RUNS = "/ops/prediction/refresh-runs";
    private static final String ERRORS = "/ops/prediction/forecast-errors";
    private static final String PERIOD = "?from=2026-12-19T08:00:00%2B09:00&to=2026-12-19T08:20:00%2B09:00";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListRefreshRuns listRefreshRuns;

    @MockitoBean
    GetForecastErrors getForecastErrors;

    private static OffsetDateTime at(String time) {
        return OffsetDateTime.parse("2026-12-19T" + time + "+09:00").withOffsetSameInstant(ZoneOffset.UTC);
    }

    private static QueryPeriod period() {
        return new QueryPeriod(
                OffsetDateTime.parse("2026-12-19T08:00:00+09:00"), OffsetDateTime.parse("2026-12-19T08:20:00+09:00"));
    }

    @Test
    @DisplayName("API-PRD-05 명세의 예시대로 답한다. 건너뛴 회차의 호출은 빈 배열이다")
    void answersRuns() throws Exception {
        RefreshRun run =
                new RefreshRun(at("08:00:00"), "FINISHED", null, 2698, 2, 1, false, at("07:57:30"), at("08:00:00"));
        RefreshCall mileage = new RefreshCall(
                at("08:00:00"),
                ApiType.MILEAGE,
                "FAILED",
                "API_TIMEOUT",
                "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
                1249L,
                null,
                "bundle-2026-12-18",
                2,
                30000,
                false,
                0,
                0,
                0,
                0,
                0,
                "DELAYED",
                true,
                at("07:59:06"));
        RefreshCall truck = new RefreshCall(
                at("08:00:00"),
                ApiType.TRUCK,
                "RUNNING",
                null,
                null,
                null,
                "FULL_PLAN",
                null,
                0,
                null,
                true,
                2540,
                158,
                2696,
                298,
                7,
                null,
                false,
                null);
        RefreshRun skipped =
                new RefreshRun(at("07:50:00"), "SKIPPED", "TENANT_NOT_TARGET", 0, 0, 0, true, at("07:47:30"), null);
        when(listRefreshRuns.execute(period(), null, null, 144))
                .thenReturn(new ListRefreshRunsResult(
                        List.of(
                                new RefreshRunResult(run, List.of(mileage, truck)),
                                new RefreshRunResult(skipped, List.of())),
                        "N",
                        144));

        send(RUNS + PERIOD).andExpect(status().isOk()).andExpect(content().json("""
                {"data":[
                  {"baseAt":"2026-12-19T08:00:00+09:00","status":"FINISHED","reason":null,"inputStationCount":2698,
                   "omittedStationCount":2,"noOpsCenterCount":1,"isUsageLagged":false,
                   "startedAt":"2026-12-19T07:57:30+09:00","finishedAt":"2026-12-19T08:00:00+09:00","calls":[
                    {"apiType":"MILEAGE","status":"FAILED","reason":"API_TIMEOUT",
                     "requestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632102","policySeq":1249,"requestType":null,
                     "bundleVersion":"bundle-2026-12-18","attemptCount":2,"responseMs":30000,"isPartial":false,
                     "resultStationCount":0,"heldStationCount":0,"standardStationCount":0,"planStationCount":0,
                     "payStationCount":0,"stateAfter":"DELAYED","isStateChanged":true,
                     "finishedAt":"2026-12-19T07:59:06+09:00"},
                    {"apiType":"TRUCK","status":"RUNNING","reason":null,"requestId":null,"policySeq":null,
                     "requestType":"FULL_PLAN","bundleVersion":null,"attemptCount":0,"responseMs":null,
                     "isPartial":true,"resultStationCount":2540,"heldStationCount":158,"standardStationCount":2696,
                     "planStationCount":298,"payStationCount":7,"stateAfter":null,"isStateChanged":false,
                     "finishedAt":null}]},
                  {"baseAt":"2026-12-19T07:50:00+09:00","status":"SKIPPED","reason":"TENANT_NOT_TARGET",
                   "inputStationCount":0,"omittedStationCount":0,"noOpsCenterCount":0,"isUsageLagged":true,
                   "startedAt":"2026-12-19T07:47:30+09:00","finishedAt":null,"calls":[]}],
                 "page":{"nextCursor":"N","size":144}}
                """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-PRD-06 명세의 예시대로 답한다. 낼 수 없는 값은 null이다")
    void answersErrors() throws Exception {
        when(getForecastErrors.execute(new ForecastFilter(period(), null, null), false))
                .thenReturn(new GetForecastErrorsResult(
                        List.of(new Summary(
                                30,
                                "fc-2026-12-10",
                                "USAGE_ONLY",
                                512,
                                new BigDecimal("0.4"),
                                new BigDecimal("0.35"),
                                null)),
                        List.of(
                                new Coverage(30, "fc-2026-12-10", 388800, 388512, 0, new BigDecimal("0.9993")),
                                new Coverage(60, "fc-2026-12-10", 3, 0, 3, null)),
                        List.of(new Daily(
                                LocalDate.parse("2026-12-18"),
                                30,
                                "fc-2026-12-10",
                                388512,
                                new BigDecimal("1.42"),
                                new BigDecimal("1.37"),
                                new BigDecimal("2.9")))));

        send(ERRORS + PERIOD).andExpect(status().isOk()).andExpect(content().json("""
                {"data":{
                  "summaries":[{"horizonMin":30,"forecastModelVersion":"fc-2026-12-10","calcScope":"USAGE_ONLY",
                    "errorCount":512,"rentMae":0.4,"returnMae":0.35,"stockMae":null}],
                  "coverages":[{"horizonMin":30,"forecastModelVersion":"fc-2026-12-10","forecastCount":388800,
                    "errorCount":388512,"pendingCount":0,"coverageRate":0.9993},
                   {"horizonMin":60,"forecastModelVersion":"fc-2026-12-10","forecastCount":3,"errorCount":0,
                    "pendingCount":3,"coverageRate":null}],
                  "daily":[{"date":"2026-12-18","horizonMin":30,"forecastModelVersion":"fc-2026-12-10",
                    "errorCount":388512,"rentMae":1.42,"returnMae":1.37,"stockMae":2.9}]}}
                """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-PRD-05 API-PRD-06 선택 조건을 그대로 넘긴다")
    void passesConditions() throws Exception {
        when(listRefreshRuns.execute(any(), any(), any(), anyInt()))
                .thenReturn(new ListRefreshRunsResult(List.of(), null, 500));
        when(getForecastErrors.execute(any(), anyBoolean()))
                .thenReturn(new GetForecastErrorsResult(List.of(), List.of(), List.of()));

        send(RUNS + PERIOD + "&bundleVersion=bundle 1&cursor=C&size=500").andExpect(status().isOk());
        send(ERRORS + PERIOD + "&forecastModelVersion=fc-1&stationId=001-S1&excludeIntervened=true")
                .andExpect(status().isOk());

        verify(listRefreshRuns).execute(period(), "bundle 1", "C", 500);
        verify(getForecastErrors).execute(new ForecastFilter(period(), "fc-1", "001-S1"), true);
    }

    @ParameterizedTest
    @ValueSource(strings = {RUNS, ERRORS})
    @DisplayName("F-PRD-02 E1 조회 시작이 끝보다 늦거나 같으면 거절한다")
    void rejectsPeriod(String path) throws Exception {
        for (String from : List.of("2026-12-19T08:20:00%2B09:00", "2026-12-19T08:20:01%2B09:00")) {
            send(path + "?from=" + from + "&to=2026-12-19T08:20:00%2B09:00")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("PRD_INVALID_PERIOD"));
        }
        verifyNoInteractions(listRefreshRuns, getForecastErrors);
    }

    @Test
    @DisplayName("PRD_INVALID_INPUT 기간이 없거나 형식·범위가 틀리고, 버전·크기·대여소 번호의 형식이 틀리면 400이다")
    void rejectsInvalid() throws Exception {
        String longText = "v".repeat(41);
        for (String url : List.of(
                RUNS,
                RUNS + "?from=2026-12-19T08:00:00%2B09:00",
                RUNS + "?from=2026-12-19&to=2026-12-20",
                RUNS + "?from=2026-12-19T08:00:00Z&to=%2B294277-01-01T00:00:00Z",
                RUNS + PERIOD + "&size=0",
                RUNS + PERIOD + "&size=501",
                RUNS + PERIOD + "&bundleVersion=" + longText,
                RUNS + PERIOD + "&bundleVersion=a%00",
                ERRORS + PERIOD + "&forecastModelVersion=" + longText,
                ERRORS + PERIOD + "&stationId=001_S1",
                ERRORS + PERIOD + "&excludeIntervened=maybe")) {
            send(url)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("PRD_INVALID_INPUT"));
        }
        verifyNoInteractions(listRefreshRuns, getForecastErrors);
    }

    @ParameterizedTest
    @ValueSource(strings = {RUNS, ERRORS})
    @DisplayName("PRD_TENANT_MISMATCH 이 지역의 지자체가 아니면 403, PRD_SERVICE_UNAVAILABLE 읽지 못하면 503이다")
    void rejectsOtherTenant(String path) throws Exception {
        mvc.perform(get(URI.create(path + PERIOD)).with(root(new TenantId("002"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PRD_TENANT_MISMATCH"));

        BusinessException unavailable = new BusinessException(PredictionErrorCode.PRD_SERVICE_UNAVAILABLE);
        when(listRefreshRuns.execute(any(), any(), any(), anyInt())).thenThrow(unavailable);
        when(getForecastErrors.execute(any(), anyBoolean())).thenThrow(unavailable);
        send(path + PERIOD)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PRD_SERVICE_UNAVAILABLE"));
    }

    private static TrustedRequests root(TenantId tenantId) {
        return TrustedRequests.fromGateway().tenant(tenantId).user(UserRole.ROOT, ROOT);
    }

    private ResultActions send(String url) throws Exception {
        return mvc.perform(get(URI.create(url.replace(" ", "%20"))).with(root(TestNumbers.SEOUL)));
    }
}
