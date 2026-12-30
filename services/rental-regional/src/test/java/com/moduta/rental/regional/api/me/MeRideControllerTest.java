package com.moduta.rental.regional.api.me;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.me.mapper.MeRideApiMapperImpl;
import com.moduta.rental.regional.application.rental.GetMyRide;
import com.moduta.rental.regional.application.rental.dto.GetMyRideResult;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.report.UserReport;
import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(MeRideController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, MeRideApiMapperImpl.class})
class MeRideControllerTest {

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final String RIDE = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final OffsetDateTime ENDED_AT = OffsetDateTime.parse("2026-12-19T06:20:40Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    GetMyRide getMyRide;

    @Test
    @DisplayName("API-RNT-10 로그인한 회원의 번호를 넘기고 명세의 필드대로 답한다. 신고 대상은 주지 않는다")
    void getsRide() throws Exception {
        UserReport report =
                new UserReport("001-P1", ReportType.RETURN_FAIL, TargetType.RENTAL, ENDED_AT, "RECEIVED", null, null);
        when(getMyRide.execute(RIDE, USER))
                .thenReturn(GetMyRideResult.builder()
                        .rideId(RIDE)
                        .tenantId("001")
                        .bikeNo("001-000123")
                        .startedAt(OffsetDateTime.parse("2026-12-19T05:00:12Z"))
                        .endedAt(ENDED_AT)
                        .rentStationId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632101")
                        .returnStationId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632102")
                        .endReason(EndReason.RETURNED)
                        .feeAmount(1000)
                        .reports(List.of(report))
                        .build());

        send().andExpect(status().isOk()).andExpect(content().json("""
                {"data":{"rideId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","tenantId":"001","bikeNo":"001-000123",
                 "startedAt":"2026-12-19T14:00:12+09:00","endedAt":"2026-12-19T15:20:40+09:00",
                 "rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
                 "returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","endReason":"RETURNED",
                 "feeAmount":1000,"legacyFeeUnit":null,
                 "reports":[{"reportId":"001-P1","reportType":"RETURN_FAIL","reportedAt":"2026-12-19T15:20:40+09:00",
                   "status":"RECEIVED","resolution":null,"resolvedAt":null}]}}
                """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @CsvSource({"RNT_TENANT_MISMATCH,403", "RNT_RIDE_NOT_FOUND,404"})
    @DisplayName("API-RNT-10 다른 지자체의 번호면 403, 없는 내역이면 404로 답한다")
    void answersRejection(RentalErrorCode code, int httpStatus) throws Exception {
        when(getMyRide.execute(any(), any())).thenThrow(new BusinessException(code));

        send().andExpect(status().is(httpStatus)).andExpect(jsonPath("$.code").value(code.name()));
    }

    private ResultActions send() throws Exception {
        return mvc.perform(get("/me/rental/rides/" + RIDE)
                .with(TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL).user(UserRole.CITIZEN, USER)));
    }
}
