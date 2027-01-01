package com.moduta.prediction.api.publicapi;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.prediction.api.publicapi.mapper.PublicSaturationApiMapperImpl;
import com.moduta.prediction.application.query.GetSaturationLevels;
import com.moduta.prediction.application.query.dto.GetSaturationLevelsResult;
import com.moduta.prediction.application.query.dto.GetSaturationLevelsResult.Station;
import com.moduta.prediction.config.PredictionConfig;
import com.moduta.prediction.domain.PredictionErrorCode;
import com.moduta.prediction.domain.saturation.SaturationLevel;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(PublicSaturationController.class)
@ActiveProfiles("test")
@Import({PredictionConfig.class, PublicSaturationApiMapperImpl.class})
class PublicSaturationControllerTest {

    private static final String S1 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String S2 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private static final String S3 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    GetSaturationLevels getSaturationLevels;

    @Test
    @DisplayName("API-PRD-01 로그인하지 않은 요청에 명세의 예시대로 답한다")
    void answersLevels() throws Exception {
        when(getSaturationLevels.execute(List.of(S1, S2, S3)))
                .thenReturn(new GetSaturationLevelsResult(
                        OffsetDateTime.parse("2026-12-18T23:10:00Z"),
                        List.of(
                                new Station(S1, SaturationLevel.SHORTAGE),
                                new Station(S2, SaturationLevel.UNAVAILABLE),
                                new Station(S3, null))));

        send(TestNumbers.SEOUL, body(List.of(S1, S2, S3)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"baseAt":"2026-12-19T08:10:00+09:00","stations":[
                          {"stationId":"%s","saturationLevel":"SHORTAGE"},
                          {"stationId":"%s","saturationLevel":"UNAVAILABLE"},
                          {"stationId":"%s","saturationLevel":null}]}}
                        """.formatted(S1, S2, S3), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-PRD-01 한 번에 200곳까지 받고, 저장한 회차가 없으면 기준 시각이 null이다")
    void acceptsLimit() throws Exception {
        List<String> ids = Collections.nCopies(200, S1);
        when(getSaturationLevels.execute(ids)).thenReturn(new GetSaturationLevelsResult(null, List.of()));

        send(TestNumbers.SEOUL, body(ids))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"data\":{\"baseAt\":null,\"stations\":[]}}", JsonCompareMode.STRICT));
    }

    static Stream<String> invalidBodies() {
        return Stream.of(
                "",
                "{}",
                "{\"stationIds\":null}",
                "{\"stationIds\":[]}",
                "{\"stationIds\":[null]}",
                "{\"stationIds\":[\"\"]}",
                "{\"stationIds\":[\"001-S1\\u0000\"]}",
                body(List.of("1".repeat(41))),
                body(Collections.nCopies(201, S1)));
    }

    @ParameterizedTest
    @MethodSource("invalidBodies")
    @DisplayName("PRD_INVALID_INPUT 대여소 번호가 없거나 200개를 넘거나 형식이 틀리면 400이다")
    void rejectsInvalid(String body) throws Exception {
        send(TestNumbers.SEOUL, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PRD_INVALID_INPUT"));
        verifyNoInteractions(getSaturationLevels);
    }

    @Test
    @DisplayName("F-PRD-01 E1 다른 지자체의 요청은 거절한다")
    void rejectsOtherTenant() throws Exception {
        send(new TenantId("002"), body(List.of(S1)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PRD_TENANT_MISMATCH"));
        verifyNoInteractions(getSaturationLevels);
    }

    @Test
    @DisplayName("PRD_SERVICE_UNAVAILABLE 저장소를 읽지 못하면 503이다")
    void answersUnavailable() throws Exception {
        when(getSaturationLevels.execute(any()))
                .thenThrow(new BusinessException(PredictionErrorCode.PRD_SERVICE_UNAVAILABLE));

        send(TestNumbers.SEOUL, body(List.of(S1)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PRD_SERVICE_UNAVAILABLE"));
    }

    private static String body(List<String> ids) {
        return "{\"stationIds\":[\"" + String.join("\",\"", ids) + "\"]}";
    }

    private ResultActions send(TenantId tenantId, String body) throws Exception {
        return mvc.perform(post("/prediction/saturation-queries")
                .with(TrustedRequests.fromGateway().tenant(tenantId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
