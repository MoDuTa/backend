package com.moduta.station.api.internal;

import static com.moduta.common.core.service.ServiceModule.FIELD_OPS;
import static com.moduta.common.core.service.ServiceModule.RENTAL_REGIONAL;
import static com.moduta.common.core.testing.TestNumbers.DAEJEON;
import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-11 사본 대조용 조회. API-STN-18은 같은 지자체 Field Ops만 관할표 전체를 읽는다. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class InternalAdminAreaControllerIntegrationTest {
    private static final String URL = "/internal/station/admin-areas";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Test
    @DisplayName("F-STN-11 기본 대여소가 없어도 비활성을 포함한 5,000쌍을 코드순 한 쪽으로 보낸다")
    void returnsExactBoundaryWithInactiveAreas() throws Exception {
        insertAreas(5000);
        mvc.perform(request())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(5000))
                .andExpect(jsonPath("$.data[0].districtCode").value("01000"))
                .andExpect(jsonPath("$.data[0].adminDongCode").value("0100000001"))
                .andExpect(jsonPath("$.data[0].districtName").value("가람구"))
                .andExpect(jsonPath("$.data[0].adminDongName").value("가람1동"))
                .andExpect(jsonPath("$.data[0].isActive").value(true))
                .andExpect(jsonPath("$.data[0].active").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data[4999].adminDongCode").value("0100005000"))
                .andExpect(jsonPath("$.data[4999].isActive").value(false))
                .andExpect(jsonPath("$.page.size").value(5000))
                .andExpect(jsonPath("$.page.nextCursor").hasJsonPath())
                .andExpect(jsonPath("$.page.nextCursor").isEmpty());
    }

    @Test
    @DisplayName("F-STN-11 E1 5,001쌍은 두 쪽으로 나누고 앞쪽 명칭이 바뀌면 기존 커서를 거절한다")
    void rejectsContinuationAfterEarlierNameChanges() throws Exception {
        insertAreas(5001);
        String cursor = firstCursor();
        mvc.perform(request().param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].adminDongCode").value("0100005001"))
                .andExpect(jsonPath("$.page.size").value(5000))
                .andExpect(jsonPath("$.page.nextCursor").isEmpty());

        jdbc.sql("UPDATE admin_area SET admin_dong_name='변경동' WHERE admin_dong_code='0100000001'")
                .update();
        mvc.perform(request().param("cursor", cursor))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_INVALID_INPUT"));
        assertThat(firstCursor()).isNotEqualTo(cursor);
    }

    @Test
    @DisplayName("F-STN-11 E1 관할표가 미적재이면 빈 목록 대신 조회 실패를 알린다")
    void rejectsMissingTableContents() throws Exception {
        mvc.perform(request())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_AREA_UNAVAILABLE"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "123", "wrong!"})
    @DisplayName("F-STN-11 입력 잘못된 커서를 첫 페이지로 처리하지 않는다")
    void rejectsMalformedCursor(String cursor) throws Exception {
        insertAreas(1);
        mvc.perform(request().param("cursor", cursor))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_INVALID_INPUT"));
    }

    @Test
    @DisplayName("F-STN-11 다른 서비스·타 지자체·잘못된 토큰으로 관할표를 읽을 수 없다")
    void protectsRegionalDirectory() throws Exception {
        insertAreas(1);
        mvc.perform(get(URL).with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STN_FORBIDDEN"));
        mvc.perform(get(URL).with(TrustedRequests.fromGateway().tenant(SEOUL))).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(fromService(FIELD_OPS, DAEJEON)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STN_REGION_MISMATCH"));
        mvc.perform(get(URL).with(fromService(FIELD_OPS, DAEJEON).tenant(SEOUL)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
    }

    private void insertAreas(int count) {
        jdbc.sql("""
                INSERT INTO admin_area (district_code, admin_dong_code, district_name, admin_dong_name, is_active)
                SELECT '01000', '01000' || lpad(i::text,5,'0'), '가람구', '가람' || i || '동', i % 2 = 1
                  FROM generate_series(1, :count) i ORDER BY i DESC
                """).param("count", count).update();
    }

    private MockHttpServletRequestBuilder request() {
        return get(URL).with(fromService(FIELD_OPS, SEOUL));
    }

    private String firstCursor() throws Exception {
        var response = mvc.perform(request())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(5000))
                .andExpect(jsonPath("$.page.nextCursor").isNotEmpty())
                .andReturn()
                .getResponse();
        return json.readTree(response.getContentAsByteArray())
                .path("page")
                .path("nextCursor")
                .asString();
    }
}
