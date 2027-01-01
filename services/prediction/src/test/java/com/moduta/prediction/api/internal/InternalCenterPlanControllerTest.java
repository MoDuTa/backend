package com.moduta.prediction.api.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.prediction.api.internal.mapper.InternalCenterPlanApiMapperImpl;
import com.moduta.prediction.application.query.GetCenterPlanState;
import com.moduta.prediction.application.query.dto.GetCenterPlanStateResult;
import com.moduta.prediction.config.PredictionConfig;
import com.moduta.prediction.domain.PredictionErrorCode;
import com.moduta.prediction.domain.refresh.RefreshStatus;
import com.moduta.prediction.domain.relocation.CenterPlan;
import com.moduta.prediction.domain.relocation.Direction;
import com.moduta.prediction.domain.relocation.PlannedStation;
import com.moduta.prediction.domain.relocation.StockStandard;
import com.moduta.prediction.domain.relocation.TargetSource;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(InternalCenterPlanController.class)
@ActiveProfiles("test")
@Import({PredictionConfig.class, InternalCenterPlanApiMapperImpl.class})
class InternalCenterPlanControllerTest {

    private static final String CENTER = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    GetCenterPlanState getCenterPlanState;

    private static OffsetDateTime at(String time) {
        return OffsetDateTime.parse("2026-12-19T" + time + ":00+09:00").withOffsetSameInstant(ZoneOffset.UTC);
    }

    @Test
    @DisplayName("API-PRD-07 유효한 계획을 명세의 예시대로 답한다. 보류된 목표는 NONE이 아니라 null이다")
    void answersPlan() throws Exception {
        CenterPlan plan = new CenterPlan(
                CENTER,
                "plan-20261219-0800",
                at("08:00"),
                at("10:00"),
                TargetSource.TARGET,
                at("08:10"),
                at("08:10"),
                at("08:20"),
                1250,
                at("08:10"));
        when(getCenterPlanState.execute(CENTER))
                .thenReturn(new GetCenterPlanStateResult(
                        CENTER,
                        RefreshStatus.FRESH,
                        plan,
                        List.of(
                                new PlannedStation(
                                        CENTER, new StockStandard("001-S1", 5, 10, 18), Direction.DEPLOY, 9, null),
                                new PlannedStation(
                                        CENTER, new StockStandard("001-S2", 4, 8, 15), Direction.NONE, null, null),
                                new PlannedStation(CENTER, new StockStandard("001-S3", 3, 6, 12), null, null, null))));

        send(ServiceModule.FIELD_OPS, TestNumbers.SEOUL, CENTER)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","planStatus":"VALID",
                          "refreshStatus":"FRESH","planId":"plan-20261219-0800",
                          "validFrom":"2026-12-19T08:00:00+09:00","validUntil":"2026-12-19T10:00:00+09:00",
                          "lastPolicySeq":1250,"lastBaseAt":"2026-12-19T08:10:00+09:00","targetSource":"TARGET",
                          "targetValidFrom":"2026-12-19T08:10:00+09:00","targetValidUntil":"2026-12-19T08:20:00+09:00",
                          "stations":[
                            {"stationId":"001-S1","minStock":5,"optimalStock":10,"maxStock":18,
                             "direction":"DEPLOY","truckTargetStock":9},
                            {"stationId":"001-S2","minStock":4,"optimalStock":8,"maxStock":15,
                             "direction":"NONE","truckTargetStock":null},
                            {"stationId":"001-S3","minStock":3,"optimalStock":6,"maxStock":12,
                             "direction":null,"truckTargetStock":null}]}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("F-PRD-06 2단계 '계획 없음'은 200이고 센터 번호와 두 상태 말고는 null이다")
    void answersNoPlan() throws Exception {
        when(getCenterPlanState.execute(CENTER))
                .thenReturn(new GetCenterPlanStateResult(CENTER, RefreshStatus.DELAYED, null, List.of()));

        send(ServiceModule.FIELD_OPS, TestNumbers.SEOUL, CENTER)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","planStatus":"NO_PLAN",
                          "refreshStatus":"DELAYED","planId":null,"validFrom":null,"validUntil":null,
                          "lastPolicySeq":null,"lastBaseAt":null,"targetSource":null,"targetValidFrom":null,
                          "targetValidUntil":null,"stations":null}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-PRD-07 field-ops가 아닌 서비스와 내부 인증이 없는 요청은 PRD_FORBIDDEN이다")
    void rejectsOtherCallers() throws Exception {
        send(ServiceModule.RENTAL_REGIONAL, TestNumbers.SEOUL, CENTER)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PRD_FORBIDDEN"));
        mvc.perform(get("/internal/prediction/centers/{centerId}/plan-state", CENTER)
                        .header("X-Tenant-ID", "001"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PRD_FORBIDDEN"));
        verifyNoInteractions(getCenterPlanState);
    }

    @Test
    @DisplayName("F-PRD-06 E1 다른 지자체의 요청은 거절한다")
    void rejectsOtherTenant() throws Exception {
        send(ServiceModule.FIELD_OPS, new TenantId("002"), CENTER)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PRD_TENANT_MISMATCH"));
        verifyNoInteractions(getCenterPlanState);
    }

    @Test
    @DisplayName("PRD_INVALID_INPUT 센터 번호가 40자를 넘으면 400이다")
    void rejectsInvalidCenter() throws Exception {
        send(ServiceModule.FIELD_OPS, TestNumbers.SEOUL, "c".repeat(41))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PRD_INVALID_INPUT"));
        verifyNoInteractions(getCenterPlanState);
    }

    @Test
    @DisplayName("PRD_SERVICE_UNAVAILABLE 저장소를 읽지 못하면 503이다")
    void answersUnavailable() throws Exception {
        when(getCenterPlanState.execute(any()))
                .thenThrow(new BusinessException(PredictionErrorCode.PRD_SERVICE_UNAVAILABLE));

        send(ServiceModule.FIELD_OPS, TestNumbers.SEOUL, CENTER)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PRD_SERVICE_UNAVAILABLE"));
    }

    private ResultActions send(ServiceModule caller, TenantId tenantId, String centerId) throws Exception {
        return mvc.perform(get("/internal/prediction/centers/{centerId}/plan-state", centerId)
                .with(TrustedRequests.fromService(caller, tenantId)));
    }
}
