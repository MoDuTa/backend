package com.moduta.statistics.api.internal;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.statistics.api.internal.mapper.InternalReconScopeApiMapperImpl;
import com.moduta.statistics.application.recon.GetReconScope;
import com.moduta.statistics.application.recon.dto.ReconScopeResult;
import com.moduta.statistics.application.recon.dto.ReconScopeResult.SourceReconScopeResult;
import com.moduta.statistics.config.StatisticsConfiguration;
import com.moduta.statistics.domain.StatisticsErrorCode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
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

@WebMvcTest(InternalReconScopeController.class)
@ActiveProfiles("test")
@Import({StatisticsConfiguration.class, InternalReconScopeApiMapperImpl.class})
class InternalReconScopeControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    GetReconScope getReconScope;

    @Test
    @DisplayName("API-STT-03 대조 완료된 지자체의 마감 결과를 명세 JSON 형식(isAllCompleted 포함)으로 반환한다")
    void returnsCompletedReconScopeInSpecFormat() throws Exception {
        ReconScopeResult result = ReconScopeResult.builder()
                .tenantId("001")
                .allCompleted(true)
                .sources(List.of(SourceReconScopeResult.builder()
                        .sourceService("RENTAL")
                        .scopeStatus("COMPLETED")
                        .closingDate(LocalDate.of(2026, 12, 10))
                        .lastDoneDate(LocalDate.of(2026, 12, 10))
                        .pendingCount(0)
                        .closedAt(OffsetDateTime.parse("2026-12-11T02:07:31+09:00"))
                        .build()))
                .build();

        when(getReconScope.execute("001")).thenReturn(result);

        mvc.perform(get("/internal/statistics/recon-scopes/001")
                        .with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {
                          "data": {
                            "tenantId": "001",
                            "isAllCompleted": true,
                            "sources": [
                              {
                                "sourceService": "RENTAL",
                                "scopeStatus": "COMPLETED",
                                "closingDate": "2026-12-10",
                                "lastDoneDate": "2026-12-10",
                                "pendingCount": 0,
                                "closedAt": "2026-12-11T02:07:31+09:00"
                              }
                            ]
                          }
                        }
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-STT-03 허용되지 않은 내부 호출자는 403 STT_FORBIDDEN으로 거절한다")
    void rejectsUnauthorizedInternalCaller() throws Exception {
        mvc.perform(get("/internal/statistics/recon-scopes/001")
                        .with(TrustedRequests.fromService(ServiceModule.BILLING)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STT_FORBIDDEN"));
    }

    @Test
    @DisplayName("API-STT-03 사본이 없는 지자체는 404 STT_TENANT_NOT_FOUND로 답한다")
    void returnsNotFoundWhenTenantMissing() throws Exception {
        when(getReconScope.execute("999")).thenThrow(new BusinessException(StatisticsErrorCode.STT_TENANT_NOT_FOUND));

        mvc.perform(get("/internal/statistics/recon-scopes/999")
                        .with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STT_TENANT_NOT_FOUND"));
    }

    @Test
    @DisplayName("API-STT-03 지자체 번호 형식 오류는 400 STT_INVALID_INPUT으로 답한다")
    void returnsInvalidInputWhenTenantIdMalformed() throws Exception {
        when(getReconScope.execute("12")).thenThrow(new BusinessException(StatisticsErrorCode.STT_INVALID_INPUT));

        mvc.perform(get("/internal/statistics/recon-scopes/12").with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STT_INVALID_INPUT"));
    }
}
