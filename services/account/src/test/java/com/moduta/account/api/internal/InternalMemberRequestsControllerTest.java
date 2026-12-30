package com.moduta.account.api.internal;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.core.testing.TestNumbers.*;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.signup.ListMemberRequests;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(InternalMemberRequestsController.class)
class InternalMemberRequestsControllerTest {
    private static final String PATH = "/internal/account/migrations/member-requests";
    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632003";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListMemberRequests requests;

    @Test
    @DisplayName("API-ACC-94 지역 Integration에 회원 번호, 지자체 번호, 계정 요청 번호 목록만 답한다")
    void response() throws Exception {
        when(requests.execute("001", USER)).thenReturn(new ListMemberRequests.Result(USER, "001", List.of("R1", "R2")));
        mvc.perform(get(PATH)
                        .header("X-Request-ID", next())
                        .with(fromService(INTEGRATION, SEOUL))
                        .param("userId", USER))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"userId":"%s","tenantId":"001","accountRequestIds":["R1","R2"]}}
                        """.formatted(USER), JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"trace", "0193d4e7-1da0-4fa4-a501-f4c7b1632977"})
    @DisplayName("API-ACC-94 추적 번호가 없거나 UUIDv7 형식이 아니면 조회 전에 거절한다")
    void invalidRequestId(String requestId) throws Exception {
        var request = get(PATH).with(fromService(INTEGRATION, SEOUL)).param("userId", USER);
        if (requestId != null) request.header("X-Request-ID", requestId);
        mvc.perform(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        verifyNoInteractions(requests);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                "invalid",
                "0193d4e7-1da0-4fa4-a501-f4c7b1632003",
                "0193d4e7-1da0-7fa4-c501-f4c7b1632003",
                "193d4e7-1da0-7fa4-a501-f4c7b1632003"
            })
    @DisplayName("API-ACC-94 회원 번호가 없거나 UUIDv7 형식이 아니면 조회 전에 거절한다")
    void invalidUser(String user) throws Exception {
        var request = get(PATH).header("X-Request-ID", next()).with(fromService(INTEGRATION, SEOUL));
        if (user != null) request.param("userId", user);
        mvc.perform(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        verifyNoInteractions(requests);
    }

    @Test
    @DisplayName("API-ACC-94 지역 Integration이 아닌 내부 서비스의 조회를 거절한다")
    void otherCaller() throws Exception {
        mvc.perform(get(PATH)
                        .header("X-Request-ID", next())
                        .with(fromService(TENANT))
                        .param("userId", USER))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_CALLER_NOT_ALLOWED"));
        verifyNoInteractions(requests);
    }

    @Test
    @DisplayName("API-ACC-94 내부 인증이 없거나 토큰이 다른 지역의 것이면 조회할 수 없다")
    void authentication() throws Exception {
        mvc.perform(get(PATH).header("X-Request-ID", next()).param("userId", USER))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(PATH)
                        .header("X-Request-ID", next())
                        .with(fromService(INTEGRATION, SEOUL).tenant(DAEJEON))
                        .param("userId", USER))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACC_INTERNAL_AUTH_REQUIRED"));
        verifyNoInteractions(requests);
    }
}
