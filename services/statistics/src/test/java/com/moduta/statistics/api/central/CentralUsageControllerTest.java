package com.moduta.statistics.api.central;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.statistics.api.central.mapper.CentralUsageApiMapperImpl;
import com.moduta.statistics.application.usage.GetUsageStatistics;
import com.moduta.statistics.application.usage.dto.GetUsageStatisticsCommand;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult.PeriodResult;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult.SummaryResult;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult.TenantUsageResult;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult.TrendPointResult;
import com.moduta.statistics.config.StatisticsConfiguration;
import com.moduta.statistics.domain.StatisticsErrorCode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(CentralUsageController.class)
@ActiveProfiles("test")
@Import({StatisticsConfiguration.class, CentralUsageApiMapperImpl.class})
class CentralUsageControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    GetUsageStatistics getUsageStatistics;

    @Test
    @DisplayName("API-STT-01 전국 이용 현황 조회 응답을 명세의 필드명·타입·KST 시각으로 반환한다")
    void returnsNationalUsageInSpecFormat() throws Exception {
        UsageStatisticsResult result = UsageStatisticsResult.builder()
                .scope("NATIONAL")
                .period(PeriodResult.builder()
                        .startDate(LocalDate.of(2026, 11, 20))
                        .endDate(LocalDate.of(2026, 12, 19))
                        .days(30)
                        .previousStartDate(LocalDate.of(2026, 10, 21))
                        .previousEndDate(LocalDate.of(2026, 11, 19))
                        .unit("MONTH")
                        .build())
                .summary(SummaryResult.builder()
                        .tenantId(null)
                        .tenantName(null)
                        .tenantStatus(null)
                        .rentalCount(18250)
                        .uniqueUsers(5400L)
                        .uniqueUsersUnavailableReason(null)
                        .previousRentalCount(17000)
                        .rentalCountChange(1250)
                        .rentalCountChangeRate(new BigDecimal("7.4"))
                        .rentalCountChangeRateUnavailableReason(null)
                        .previousUniqueUsers(5200L)
                        .uniqueUsersChange(200L)
                        .uniqueUsersChangeRate(new BigDecimal("3.8"))
                        .uniqueUsersChangeUnavailableReason(null)
                        .reflectedAt(OffsetDateTime.parse("2026-12-19T13:58:41+09:00"))
                        .build())
                .trend(List.of(
                        TrendPointResult.builder()
                                .bucketStartDate(LocalDate.of(2026, 11, 20))
                                .bucketEndDate(LocalDate.of(2026, 11, 30))
                                .rentalCount(7000)
                                .uniqueUsers(2900L)
                                .uniqueUsersUnavailableReason(null)
                                .build(),
                        TrendPointResult.builder()
                                .bucketStartDate(LocalDate.of(2026, 12, 1))
                                .bucketEndDate(LocalDate.of(2026, 12, 19))
                                .rentalCount(11250)
                                .uniqueUsers(4100L)
                                .uniqueUsersUnavailableReason(null)
                                .build()))
                .tenants(List.of(TenantUsageResult.builder()
                        .tenantId("001")
                        .tenantName("서울특별시")
                        .tenantStatus("ACTIVE")
                        .rentalCount(12000)
                        .uniqueUsers(4100L)
                        .uniqueUsersUnavailableReason(null)
                        .reflectedAt(OffsetDateTime.parse("2026-12-19T13:58:41+09:00"))
                        .build()))
                .build();

        when(getUsageStatistics.execute(any())).thenReturn(result);

        mvc.perform(get("/central/statistics/usage")
                        .param("period", "1M")
                        .param("unit", "MONTH")
                        .with(TrustedRequests.fromGateway().user(UserRole.CENTRAL_MASTER, "U1")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {
                          "data": {
                            "scope": "NATIONAL",
                            "period": {
                              "startDate": "2026-11-20",
                              "endDate": "2026-12-19",
                              "days": 30,
                              "previousStartDate": "2026-10-21",
                              "previousEndDate": "2026-11-19",
                              "unit": "MONTH"
                            },
                            "summary": {
                              "tenantId": null,
                              "tenantName": null,
                              "tenantStatus": null,
                              "rentalCount": 18250,
                              "uniqueUsers": 5400,
                              "uniqueUsersUnavailableReason": null,
                              "previousRentalCount": 17000,
                              "rentalCountChange": 1250,
                              "rentalCountChangeRate": 7.4,
                              "rentalCountChangeRateUnavailableReason": null,
                              "previousUniqueUsers": 5200,
                              "uniqueUsersChange": 200,
                              "uniqueUsersChangeRate": 3.8,
                              "uniqueUsersChangeUnavailableReason": null,
                              "reflectedAt": "2026-12-19T13:58:41+09:00"
                            },
                            "trend": [
                              {
                                "bucketStartDate": "2026-11-20",
                                "bucketEndDate": "2026-11-30",
                                "rentalCount": 7000,
                                "uniqueUsers": 2900,
                                "uniqueUsersUnavailableReason": null
                              },
                              {
                                "bucketStartDate": "2026-12-01",
                                "bucketEndDate": "2026-12-19",
                                "rentalCount": 11250,
                                "uniqueUsers": 4100,
                                "uniqueUsersUnavailableReason": null
                              }
                            ],
                            "tenants": [
                              {
                                "tenantId": "001",
                                "tenantName": "서울특별시",
                                "tenantStatus": "ACTIVE",
                                "rentalCount": 12000,
                                "uniqueUsers": 4100,
                                "uniqueUsersUnavailableReason": null,
                                "reflectedAt": "2026-12-19T13:58:41+09:00"
                              }
                            ]
                          }
                        }
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<GetUsageStatisticsCommand> captor = ArgumentCaptor.forClass(GetUsageStatisticsCommand.class);
        verify(getUsageStatistics).execute(captor.capture());
        assertThat(captor.getValue().getPeriod()).isEqualTo("1M");
        assertThat(captor.getValue().getUnit()).isEqualTo("MONTH");
        assertThat(captor.getValue().getTenantId()).isNull();
    }

    @Test
    @DisplayName("F-STT-01 E1 허용 기간 위반은 400 STT_INVALID_PERIOD와 명세 문구로 답한다")
    void returnsInvalidPeriodError() throws Exception {
        when(getUsageStatistics.execute(any()))
                .thenThrow(new BusinessException(StatisticsErrorCode.STT_INVALID_PERIOD));

        mvc.perform(get("/central/statistics/usage")
                        .param("startDate", "2026-12-20")
                        .param("endDate", "2026-12-19")
                        .param("unit", "DAY")
                        .with(TrustedRequests.fromGateway().user(UserRole.CENTRAL_GENERAL, "U2")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STT_INVALID_PERIOD"))
                .andExpect(jsonPath("$.message").value("조회 기간은 최대 1년, 오늘까지 입력할 수 있습니다."));
    }

    @Test
    @DisplayName("API-STT-01 입력 형식 오류는 400 STT_INVALID_INPUT으로 답한다")
    void returnsInvalidInputError() throws Exception {
        when(getUsageStatistics.execute(any())).thenThrow(new BusinessException(StatisticsErrorCode.STT_INVALID_INPUT));

        mvc.perform(get("/central/statistics/usage")
                        .param("period", "1M")
                        .param("startDate", "2026-12-01")
                        .param("unit", "DAY")
                        .with(TrustedRequests.fromGateway().user(UserRole.CENTRAL_MASTER, "U1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STT_INVALID_INPUT"));
    }
}
