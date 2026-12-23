package com.moduta.fieldops.infra.client;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.fieldops.domain.FieldOpsErrorCode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-01 행정구역 기준표의 잘린 응답과 모순 검증. */
class StationAreasTest {
    private final StationHttpClient station = mock(StationHttpClient.class);
    private final StationAreas areas = new StationAreas(station);
    private final JsonMapper json = JsonMapper.builder().build();
    private static final String ROW = """
 {"districtCode":"02000","districtName":"테스트구","adminDongCode":"0200012345","adminDongName":"가람동","isActive":true}
 """;

    private void first(String rows, String page) {
        when(station.areas(null)).thenReturn(json.readTree("{\"data\":[" + rows + "],\"page\":" + page + "}"));
    }

    private void unavailable() {
        assertThatThrownBy(areas::read)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(FieldOpsErrorCode.FOP_AREA_UNAVAILABLE));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"size\":5000}",
                "{\"size\":0,\"nextCursor\":null}",
                "{\"size\":5000,\"nextCursor\":false}",
                "{\"size\":5000,\"nextCursor\":\"\"}"
            })
    @DisplayName("F-FOP-01 커서 누락·형식 오류와 응답 건수 모순은 마지막 페이지로 간주하지 않는다")
    void malformed(String page) {
        first(ROW, page);
        unavailable();
    }

    @Test
    @DisplayName("F-FOP-01 기준표가 비어 있으면 미적재로 처리한다")
    void empty() {
        first("", "{\"size\":5000,\"nextCursor\":null}");
        unavailable();
    }

    @Test
    @DisplayName("F-FOP-01 같은 활성 동이 두 구에 존재하면 임의로 부모를 결정하지 않는다")
    void ambiguous() {
        first(ROW + "," + ROW.replace("\"02000\"", "\"03000\""), "{\"size\":5000,\"nextCursor\":null}");
        unavailable();
    }

    @Test
    @DisplayName("F-FOP-01 문자열 형태의 활성 여부를 참으로 해석하지 않는다")
    void strict() {
        first(ROW.replace("true", "\"true\""), "{\"size\":5000,\"nextCursor\":null}");
        unavailable();
    }

    @Test
    @DisplayName("F-FOP-01 반복 커서가 오면 더 이상 호출하지 않는다")
    void repeated() {
        first(ROW, "{\"size\":5000,\"nextCursor\":\"repeat\"}");
        when(station.areas("repeat"))
                .thenReturn(
                        json.readTree("{\"data\":[" + ROW + "],\"page\":{\"size\":5000,\"nextCursor\":\"repeat\"}}"));
        unavailable();
        verify(station).areas("repeat");
    }
}
