package com.moduta.account;

import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.page.CursorCodec;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** API-ACC-64 청구 담당자 상태 목록과 EV-ACC-08의 대조. */
class BillingOperatorIntegrationTest extends StaffIntegrationSupport {
    private static final String PATH = "/internal/account/billing-operators";
    private static final String ADMINS = "/central/account/admins";

    @Autowired
    JsonMapper json;

    @Autowired
    CursorCodec cursors;

    private MockHttpServletRequestBuilder list() {
        return get(PATH).with(fromService(ServiceModule.BILLING));
    }

    @Test
    @DisplayName("API-ACC-64 F-ACC-11 발급·F-ACC-13 중지·재개마다 EV-ACC-08과 같은 세 항목만 반환한다")
    void followsAccountChanges() throws Exception {
        var master = staff("CENTRAL_MASTER", null, "중앙관리");
        var issued = mvc.perform(post(ADMINS)
                        .with(as(master))
                        .contentType("application/json")
                        .content("""
                {"issueRequestId":"%s","name":"김담당","roleCode":"BILLING_OPERATOR"}
                """.formatted(id())))
                .andExpect(status().isOk())
                .andReturn();
        String accountId = json.readTree(issued.getResponse().getContentAsByteArray())
                .path("data")
                .path("accountId")
                .asString();
        assertMatchesEvent(accountId, "ACTIVE", 1);
        mvc.perform(post(ADMINS + "/" + accountId + "/stops")
                        .with(as(master))
                        .contentType("application/json")
                        .content("{\"expectedStateVersion\":1}"))
                .andExpect(status().isOk());
        assertMatchesEvent(accountId, "STOPPED", 2);
        mvc.perform(post(ADMINS + "/" + accountId + "/resumes")
                        .with(as(master))
                        .contentType("application/json")
                        .content("{\"expectedStateVersion\":2}"))
                .andExpect(status().isOk());
        assertMatchesEvent(accountId, "ACTIVE", 3);
        assertThat(events("EV-ACC-08")).isEqualTo(3);
    }

    private void assertMatchesEvent(String id, String expectedStatus, int version) throws Exception {
        String event = jdbc.sql("""
                SELECT (payload - 'changedAt')::text FROM outbox_event
                WHERE event_type='EV-ACC-08' AND message_key=? AND payload->>'stateVersion'=?
                """)
                .params(id, Integer.toString(version))
                .query(String.class)
                .single();
        mvc.perform(list())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].accountId").value(id))
                .andExpect(jsonPath("$.data[0].status").value(expectedStatus))
                .andExpect(jsonPath("$.data[0].stateVersion").value(version))
                .andExpect(jsonPath("$.data[0].length()").value(3))
                .andExpect(content().json("""
                    {"data":[%s],"page":{"nextCursor":null,"size":100}}
                    """.formatted(event), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-ACC-64 다른 역할만 있으면 기본 크기와 빈 목록, null 커서를 반환한다")
    void empty() throws Exception {
        staff("ACCOUNT_OPERATOR", null, "계정담당");
        staff("CENTRAL_GENERAL", null, "중앙일반");
        staff("DRIVER", "001", "지역기사");
        mvc.perform(list()).andExpect(status().isOk()).andExpect(content().json("""
            {"data":[],"page":{"nextCursor":null,"size":100}}
            """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-ACC-64 계정 번호순으로 한 건씩 순회하며 중지·사용 계정을 빠짐없이 한 번씩 반환한다")
    void pages() throws Exception {
        var first = staff("BILLING_OPERATOR", null, "첫담당");
        staff("CENTRAL_GENERAL", null, "중앙일반");
        var second = staff("BILLING_OPERATOR", null, "둘담당");
        var third = staff("BILLING_OPERATOR", null, "셋담당");
        jdbc.sql("UPDATE account SET status='STOPPED',stop_reason='ADMIN',state_version=4294967296 WHERE account_id=?")
                .param(second.id())
                .update();

        var ids = new ArrayList<String>();
        var request = list().param("size", "1");
        for (int i = 0; i < 3; i++) {
            var result = mvc.perform(request)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page.size").value(1))
                    .andExpect(jsonPath("$.data.length()").value(1))
                    .andReturn();
            var body = json.readTree(result.getResponse().getContentAsByteArray());
            var item = body.path("data").get(0);
            ids.add(item.path("accountId").asString());
            if (i == 1) {
                assertThat(item.path("status").asString()).isEqualTo("STOPPED");
                assertThat(item.path("stateVersion").asLong()).isEqualTo(4294967296L);
            }
            var next = body.path("page").path("nextCursor");
            if (i == 2) {
                assertThat(next.isNull()).isTrue();
            } else {
                assertThat(next.asString()).isNotBlank();
                request = list().param("size", "1").param("cursor", next.asString());
            }
        }
        assertThat(ids).containsExactly(first.id(), second.id(), third.id());
    }

    @Test
    @DisplayName("API-ACC-64 기본 100건과 임시 상한 1,000건을 실제 조회에 적용한다")
    void pageSizes() throws Exception {
        jdbc.sql("""
            INSERT INTO account(account_id,role_code,login_id,status)
            SELECT '0193d4e7-1da0-7fa4-a501-' || lpad(n::text,12,'0'), 'BILLING_OPERATOR',
                   'billing_op_' || lpad(n::text,4,'0'), 'ACTIVE'
            FROM generate_series(1,1001) n
            """).update();
        mvc.perform(list())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(100))
                .andExpect(jsonPath("$.page.size").value(100))
                .andExpect(jsonPath("$.page.nextCursor").isString());
        mvc.perform(list().param("size", "1000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1000))
                .andExpect(jsonPath("$.page.size").value(1000))
                .andExpect(jsonPath("$.page.nextCursor").isString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "-1", "1001", "abc", "2147483648"})
    @DisplayName("API-ACC-64 쪽 크기 범위와 정수 형식을 검사한다")
    void invalidSize(String size) throws Exception {
        mvc.perform(list().param("size", size))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
    }

    @Test
    @DisplayName("API-ACC-64 잘못된 커서와 배송기사 목록의 커서를 거절한다")
    void invalidCursor() throws Exception {
        for (String cursor : List.of(
                "",
                "%%%",
                cursors.encode("zzz", PATH),
                cursors.encode("0193d4e7-1da0-4fa4-a501-f4c7b1632031", PATH),
                cursors.encode(id(), "driver-versions", "001"))) {
            mvc.perform(list().param("cursor", cursor))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_CURSOR"));
        }
    }

    @Test
    @DisplayName("API-ACC-64 내부 인증이 없거나 토큰과 호출자가 다르면 401이다")
    void authentication() throws Exception {
        mvc.perform(get(PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACC_INTERNAL_AUTH_REQUIRED"));
        mvc.perform(get(PATH).with(fromService(ServiceModule.TENANT).header("X-Internal-Service", "billing")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACC_INTERNAL_AUTH_REQUIRED"));
    }

    @Test
    @DisplayName("API-ACC-64 내부 인증을 통과해도 billing 외의 서비스는 403이다")
    void forbidden() throws Exception {
        mvc.perform(get(PATH).with(fromService(ServiceModule.NOTIFICATION)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_CALLER_NOT_ALLOWED"));
    }
}
