package com.moduta.rental.regional.api.internal;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.internal.mapper.InternalFieldStatusApiMapperImpl;
import com.moduta.rental.regional.application.field.GetFieldStatus;
import com.moduta.rental.regional.application.field.dto.GetFieldStatusResult;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.field.OutsideTarget;
import com.moduta.rental.regional.domain.field.StationAvailability;
import com.moduta.rental.regional.domain.field.StationTarget;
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
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(InternalFieldStatusController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalFieldStatusApiMapperImpl.class})
class InternalFieldStatusControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    GetFieldStatus getFieldStatus;

    @Test
    @DisplayName("API-RNT-39 세 목록을 명세의 필드와 한국 시각으로 답한다")
    void answersFieldStatus() throws Exception {
        when(getFieldStatus.execute())
                .thenReturn(new GetFieldStatusResult(
                        OffsetDateTime.parse("2026-12-19T01:00:00Z"),
                        List.of(new StationAvailability("001-S1", 7)),
                        List.of(new StationTarget("001-000125", "001-S1", "INSPECTION")),
                        List.of(new OutsideTarget(
                                "001-000126",
                                "THEFT",
                                37.5651,
                                126.9895,
                                OffsetDateTime.parse("2026-12-19T00:50:00Z")))));

        send(ServiceModule.FIELD_OPS)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"baseAt":"2026-12-19T10:00:00+09:00",
                         "stations":[{"stationId":"001-S1","availableCount":7}],
                         "stationTargets":[{"bikeNo":"001-000125","stationId":"001-S1","reason":"INSPECTION"}],
                         "outsideTargets":[{"bikeNo":"001-000126","reason":"THEFT","latitude":37.5651,
                          "longitude":126.9895,"locatedAt":"2026-12-19T09:50:00+09:00"}]}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("F-RNT-31 E1 제한 시간 안에 읽지 못했으면 503으로 답한다")
    void answersUnavailable() throws Exception {
        when(getFieldStatus.execute()).thenThrow(new BusinessException(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE));

        send(ServiceModule.FIELD_OPS)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RNT_TEMPORARILY_UNAVAILABLE"));
    }

    @Test
    @DisplayName("API 명세서 1.2 field-ops가 아닌 서비스가 부르면 403이다")
    void rejectsOtherCallers() throws Exception {
        send(ServiceModule.BIKE)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
    }

    private ResultActions send(ServiceModule caller) throws Exception {
        return mvc.perform(
                get("/internal/rental/field-status").with(TrustedRequests.fromService(caller, TestNumbers.SEOUL)));
    }
}
