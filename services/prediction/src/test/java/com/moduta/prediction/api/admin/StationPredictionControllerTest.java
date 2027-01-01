package com.moduta.prediction.api.admin;

import static org.mockito.ArgumentMatchers.any;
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
import com.moduta.prediction.api.admin.mapper.AdminStationPredictionApiMapperImpl;
import com.moduta.prediction.api.central.CentralStationPredictionController;
import com.moduta.prediction.api.ops.OpsStationPredictionController;
import com.moduta.prediction.application.query.ListStationPredictions;
import com.moduta.prediction.application.query.dto.ListStationPredictionsResult;
import com.moduta.prediction.application.query.dto.MileagePolicyResult;
import com.moduta.prediction.application.query.dto.StationPredictionResult;
import com.moduta.prediction.config.PredictionConfig;
import com.moduta.prediction.domain.PredictionErrorCode;
import com.moduta.prediction.domain.forecast.Forecast;
import com.moduta.prediction.domain.mileage.MileagePolicy;
import com.moduta.prediction.domain.refresh.ApiState;
import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.PolicyPeriod;
import com.moduta.prediction.domain.refresh.RefreshStatus;
import com.moduta.prediction.domain.relocation.Direction;
import com.moduta.prediction.domain.saturation.SaturationLevel;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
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

/** API-PRD-02~04. 세 경로가 같은 값을 같은 형식으로 답한다. */
@WebMvcTest({
    AdminStationPredictionController.class,
    CentralStationPredictionController.class,
    OpsStationPredictionController.class
})
@ActiveProfiles("test")
@Import({PredictionConfig.class, AdminStationPredictionApiMapperImpl.class})
class StationPredictionControllerTest {

    private static final String ADMIN = "0193d4e7-1da0-7fa4-a501-f4c7b1632060";
    private static final String S1 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String S2 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListStationPredictions listStationPredictions;

    private static OffsetDateTime at(String time) {
        return OffsetDateTime.parse("2026-12-19T" + time + "+09:00").withOffsetSameInstant(ZoneOffset.UTC);
    }

    private static Forecast forecast(int horizonMin, String rent, String giveback, String stock) {
        return new Forecast(
                S1, horizonMin, new BigDecimal(rent), new BigDecimal(giveback), new BigDecimal(stock), "P", "M");
    }

    private static List<ApiState> states() {
        return List.of(ApiType.FORECAST, ApiType.MILEAGE, ApiType.TRUCK).stream()
                .map(api -> new ApiState(api, RefreshStatus.FRESH, at("08:10:00"), at("06:00:00")))
                .toList();
    }

    private static StationPredictionResult station(MileagePolicyResult mileage) {
        return StationPredictionResult.builder()
                .stationId(S1)
                .target(true)
                .saturationLevel(SaturationLevel.SHORTAGE)
                .stockCount(3)
                .stockChangedAt(at("08:07:12"))
                .centerId("0193d4e7-1da0-7fa4-a501-f4c7b1632051")
                .planId("plan-20261219-0800")
                .minStock(5)
                .optimalStock(10)
                .maxStock(18)
                .standardValidFrom(at("08:00:00"))
                .standardValidUntil(at("10:00:00"))
                .direction(Direction.DEPLOY)
                .truckTargetStock(9)
                .targetValidFrom(at("08:10:00"))
                .targetValidUntil(at("08:20:00"))
                .mileagePolicy(mileage)
                .forecastBaseAt(at("08:10:00"))
                .forecasts(List.of(
                        forecast(30, "4.25", "1.5", "0.25"),
                        forecast(60, "8.1", "3.4", "-1.7"),
                        forecast(120, "14.6", "8.2", "-3.4")))
                .build();
    }

    private static final PolicyPeriod PERIOD = new PolicyPeriod(at("08:10:00"), 1250, at("08:10:00"), at("08:20:00"));

    @ParameterizedTest
    @ValueSource(strings = {"admin", "central", "ops"})
    @DisplayName("API-PRD-02 API-PRD-03 API-PRD-04 명세의 예시대로 답한다")
    void answersStations(String zone) throws Exception {
        MileagePolicyResult mileage = MileagePolicyResult.of(new MileagePolicy(S1, 0, 100, "P", "M", null), PERIOD);
        when(listStationPredictions.execute(List.of(S1), null, 100))
                .thenReturn(new ListStationPredictionsResult(
                        at("08:10:00"), states(), List.of(station(mileage)), null, 100));

        send(zone, "?stationIds=" + S1)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"baseAt":"2026-12-19T08:10:00+09:00",
                          "refreshStates":[
                            {"apiType":"FORECAST","refreshStatus":"FRESH",
                             "lastSuccessBaseAt":"2026-12-19T08:10:00+09:00","statusChangedAt":"2026-12-19T06:00:00+09:00"},
                            {"apiType":"MILEAGE","refreshStatus":"FRESH",
                             "lastSuccessBaseAt":"2026-12-19T08:10:00+09:00","statusChangedAt":"2026-12-19T06:00:00+09:00"},
                            {"apiType":"TRUCK","refreshStatus":"FRESH",
                             "lastSuccessBaseAt":"2026-12-19T08:10:00+09:00","statusChangedAt":"2026-12-19T06:00:00+09:00"}],
                          "stations":[{"stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","isTarget":true,
                            "saturationLevel":"SHORTAGE","unavailableReason":null,"stockCount":3,
                            "stockChangedAt":"2026-12-19T08:07:12+09:00",
                            "centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","planId":"plan-20261219-0800",
                            "minStock":5,"optimalStock":10,"maxStock":18,
                            "standardValidFrom":"2026-12-19T08:00:00+09:00",
                            "standardValidUntil":"2026-12-19T10:00:00+09:00",
                            "direction":"DEPLOY","truckTargetStock":9,
                            "targetValidFrom":"2026-12-19T08:10:00+09:00",
                            "targetValidUntil":"2026-12-19T08:20:00+09:00",
                            "mileagePolicy":{"isHeld":false,"isRentPaid":false,"rentAmount":0,"isReturnPaid":true,
                              "returnAmount":100,"validFrom":"2026-12-19T08:10:00+09:00",
                              "validUntil":"2026-12-19T08:20:00+09:00"},
                            "forecastBaseAt":"2026-12-19T08:10:00+09:00",
                            "forecasts":[
                              {"horizonMin":30,"expectedRent":4.25,"expectedReturn":1.5,"expectedStock":0.25},
                              {"horizonMin":60,"expectedRent":8.1,"expectedReturn":3.4,"expectedStock":-1.7},
                              {"horizonMin":120,"expectedRent":14.6,"expectedReturn":8.2,"expectedStock":-3.4}],
                            "forecastReason":null,"mileageReason":null,"truckReason":null}]},
                         "page":{"nextCursor":null,"size":100}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("D-PRD-41 보류한 마일리지는 금액을 0이 아니라 null로, 정책이 없으면 mileagePolicy를 null로 답한다")
    void answersHeldMileage() throws Exception {
        when(listStationPredictions.execute(List.of(), "C", 2))
                .thenReturn(new ListStationPredictionsResult(
                        null, states(), List.of(station(MileagePolicyResult.held(PERIOD)), station(null)), "N", 2));

        send("admin", "?cursor=C&size=2")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"baseAt":null,"stations":[
                          {"mileagePolicy":{"isHeld":true,"isRentPaid":null,"rentAmount":null,"isReturnPaid":null,
                            "returnAmount":null,"validFrom":"2026-12-19T08:10:00+09:00",
                            "validUntil":"2026-12-19T08:20:00+09:00"}},
                          {"mileagePolicy":null}]},
                         "page":{"nextCursor":"N","size":2}}
                        """, JsonCompareMode.LENIENT));
    }

    @Test
    @DisplayName("API-PRD-02 예측 대상이 아닌 대여소는 번호와 isTarget 말고는 모두 null이다")
    void answersNotTarget() throws Exception {
        when(listStationPredictions.execute(List.of(S2), null, 100))
                .thenReturn(new ListStationPredictionsResult(
                        null, List.of(), List.of(StationPredictionResult.notTarget(S2)), null, 100));

        send("admin", "?stationIds=" + S2)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"baseAt":null,"refreshStates":[],"stations":[
                          {"stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632002","isTarget":false,
                           "saturationLevel":null,"unavailableReason":null,"stockCount":null,"stockChangedAt":null,
                           "centerId":null,"planId":null,"minStock":null,"optimalStock":null,"maxStock":null,
                           "standardValidFrom":null,"standardValidUntil":null,"direction":null,
                           "truckTargetStock":null,"targetValidFrom":null,"targetValidUntil":null,
                           "mileagePolicy":null,"forecastBaseAt":null,"forecasts":null,"forecastReason":null,
                           "mileageReason":null,"truckReason":null}]},
                         "page":{"nextCursor":null,"size":100}}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "central", "ops"})
    @DisplayName("API-PRD-02 대여소 번호는 쉼표로 나눠 50개까지 받는다")
    void acceptsLimit(String zone) throws Exception {
        List<String> ids = Collections.nCopies(50, S1);
        when(listStationPredictions.execute(any(), any(), anyInt()))
                .thenReturn(new ListStationPredictionsResult(null, List.of(), List.of(), null, 500));

        send(zone, "?size=500&stationIds=" + String.join(",", ids)).andExpect(status().isOk());
        verify(listStationPredictions).execute(ids, null, 500);
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "central", "ops"})
    @DisplayName("PRD_INVALID_INPUT 대여소 번호가 50개를 넘거나 번호와 크기의 형식이 틀리면 400이다")
    void rejectsInvalid(String zone) throws Exception {
        for (String query : List.of(
                "stationIds=" + String.join(",", Collections.nCopies(51, S1)),
                "stationIds=" + S1 + ",,",
                "stationIds=" + "1".repeat(41),
                "stationIds=001_S1",
                "size=0",
                "size=501",
                "size=many")) {
            send(zone, "?" + query)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("PRD_INVALID_INPUT"));
        }
        verifyNoInteractions(listStationPredictions);
    }

    @Test
    @DisplayName("F-PRD-01 E1 대상 지자체가 이 지역이 아니거나 관리자의 소속과 다르면 거절한다")
    void rejectsOtherTenant() throws Exception {
        TenantId other = new TenantId("002");
        for (TrustedRequests user : List.of(
                user(UserRole.TENANT_MASTER, TestNumbers.SEOUL).userTenant(other),
                user(UserRole.TENANT_MASTER, TestNumbers.SEOUL),
                user(UserRole.TENANT_MASTER, other).userTenant(other))) {
            mvc.perform(get("/admin/prediction/stations").with(user))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("PRD_TENANT_MISMATCH"));
        }
        mvc.perform(get("/central/prediction/stations").with(user(UserRole.CENTRAL_MASTER, other)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PRD_TENANT_MISMATCH"));
        mvc.perform(get("/ops/prediction/stations").with(user(UserRole.ROOT, other)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PRD_TENANT_MISMATCH"));
        verifyNoInteractions(listStationPredictions);
    }

    @Test
    @DisplayName("PRD_SERVICE_UNAVAILABLE 저장소를 읽지 못하면 503이다")
    void answersUnavailable() throws Exception {
        when(listStationPredictions.execute(any(), any(), anyInt()))
                .thenThrow(new BusinessException(PredictionErrorCode.PRD_SERVICE_UNAVAILABLE));

        send("central", "")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PRD_SERVICE_UNAVAILABLE"));
    }

    private static TrustedRequests user(UserRole role, TenantId tenantId) {
        return TrustedRequests.fromGateway().tenant(tenantId).user(role, ADMIN);
    }

    private ResultActions send(String zone, String query) throws Exception {
        TrustedRequests user = switch (zone) {
            case "admin" -> user(UserRole.TENANT_GENERAL, TestNumbers.SEOUL).userTenant(TestNumbers.SEOUL);
            case "central" -> user(UserRole.CENTRAL_GENERAL, TestNumbers.SEOUL);
            default -> user(UserRole.ROOT, TestNumbers.SEOUL);
        };
        return mvc.perform(get("/" + zone + "/prediction/stations" + query).with(user));
    }
}
