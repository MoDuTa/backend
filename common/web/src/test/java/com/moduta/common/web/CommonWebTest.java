package com.moduta.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(properties = {"moduta.service-name=station", "moduta.scope=REGION", "moduta.tenant-id=001"})
class CommonWebTest {

    private static final String USER_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632010";

    @Autowired
    MockMvc mvc;

    @Test
    @DisplayName("공통 규격 3.2 infra는 tenant 외의 서비스에서 호출자로 허용되지 않는다")
    @ExtendWith(OutputCaptureExtension.class)
    void rejectsInfraOutsideTenant(CapturedOutput output) throws Exception {
        mvc.perform(get("/internal/station/caller")
                        .with(TrustedRequests.fromService(ServiceModule.INFRA)
                                .header(ModutaHeaders.REQUEST_ID, "infra-243")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STN_CALLER_NOT_ALLOWED"));
        assertThat(output.getAll()).contains("reason=TARGET_NOT_ALLOWED");
    }

    private static TrustedRequests gateway() {
        return TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL);
    }

    private static TrustedRequests integration() {
        return TrustedRequests.fromService(ServiceModule.INTEGRATION, TestNumbers.SEOUL);
    }

    private static MockHttpServletRequestBuilder item(String body) {
        return post("/internal/station/items/7")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    @Nested
    @DisplayName("응답과 오류")
    class ResponseAndError {

        @Test
        @DisplayName("규격 6장 목록은 data 배열과 page로 답하고 마지막 쪽의 nextCursor는 null이다")
        void answersPage() throws Exception {
            mvc.perform(get("/station/list").with(gateway()))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"data\":[\"a\"],\"page\":{\"nextCursor\":null,\"size\":20}}"))
                    .andExpect(content().string(containsString("\"nextCursor\":null")));
        }

        @Test
        @DisplayName("규격 6장 업무 거절은 서비스의 코드와 안내, 요청 번호로 답한다")
        void answersBusinessRejection() throws Exception {
            mvc.perform(get("/station/reject").with(gateway().header(ModutaHeaders.REQUEST_ID, "req-1")))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("STN_STATION_CLOSED"))
                    .andExpect(jsonPath("$.message").value("폐쇄한 대여소입니다."))
                    .andExpect(jsonPath("$.requestId").value("req-1"))
                    .andExpect(jsonPath("$.length()").value(3));
        }

        @ParameterizedTest
        @CsvSource({
            "/station/list?size=101, 400, STN_INVALID_REQUEST",
            "/station/list?size=many, 400, STN_INVALID_REQUEST",
            "/station/nowhere, 404, STN_NOT_FOUND",
            "/station/remote, 503, STN_SERVICE_UNAVAILABLE",
            "/station/bug, 500, STN_INTERNAL_ERROR"
        })
        @DisplayName("규격 6장 그 밖의 실패도 같은 형식이고 안쪽 오류 내용을 담지 않는다")
        void hidesInternalDetail(String path, int status, String code) throws Exception {
            mvc.perform(get(path).with(gateway()))
                    .andExpect(status().is(status))
                    .andExpect(jsonPath("$.code").value(code))
                    .andExpect(jsonPath("$.requestId").isNotEmpty())
                    .andExpect(content().string(not(containsString("secret"))))
                    .andExpect(content().string(not(containsString("비밀"))));
        }

        @ParameterizedTest
        @ValueSource(strings = {"{\"name\":\" \"}", "{\"name\":", "[]"})
        @DisplayName("규격 6장 본문이 틀리면 400이다")
        void rejectsInvalidBody(String body) throws Exception {
            mvc.perform(item(body).with(integration()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("STN_INVALID_REQUEST"));
        }
    }

    @Nested
    @DisplayName("내부 호출 인증")
    class InternalAuth {

        @Test
        @DisplayName("설계 4.10 토큰이 없으면 신뢰 헤더가 있어도 401이다")
        void rejectsWithoutToken() throws Exception {
            mvc.perform(get("/me/station/user")
                            .header(ModutaHeaders.TENANT_ID, "001")
                            .header(ModutaHeaders.USER_ID, USER_ID)
                            .header(ModutaHeaders.USER_ROLE, "CITIZEN"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("STN_INTERNAL_AUTH_REQUIRED"))
                    .andExpect(jsonPath("$.requestId").isNotEmpty());
        }

        @Test
        @DisplayName("설계 7.5 토큰이 틀리거나 다른 서비스의 이름을 대면 401이다")
        void rejectsWrongToken() throws Exception {
            mvc.perform(get("/station/log").with(gateway().header(ModutaHeaders.INTERNAL_TOKEN, "wrong")))
                    .andExpect(status().isUnauthorized());
            mvc.perform(item("{\"name\":\"a\"}").with(integration().header(ModutaHeaders.INTERNAL_SERVICE, "tenant")))
                    .andExpect(status().isUnauthorized());
            mvc.perform(get("/station/log").with(gateway().header(ModutaHeaders.INTERNAL_SERVICE, "unknown")))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("설계 7.5 지역 서비스가 다른 지자체 번호를 적으면 자기 토큰이 통하지 않는다")
        void rejectsRegionPretendingToBeAnother() throws Exception {
            mvc.perform(item("{\"name\":\"a\"}")
                            .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, TestNumbers.DAEJEON)
                                    .header(ModutaHeaders.TENANT_ID, "001")))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("설계 7.5 이름이 같은 중앙 rental과 지역 rental을 토큰으로 가린다")
        void distinguishesRentalByToken() throws Exception {
            mvc.perform(get("/internal/station/caller")
                            .with(TrustedRequests.fromService(ServiceModule.RENTAL_CENTRAL)
                                    .tenant(TestNumbers.SEOUL)))
                    .andExpect(content().string("rental.central"));
            mvc.perform(get("/internal/station/caller")
                            .with(TrustedRequests.fromService(ServiceModule.RENTAL_REGIONAL, TestNumbers.SEOUL)))
                    .andExpect(content().string("rental.region-001"));
        }

        @Test
        @DisplayName("설계 4.10 토큰을 먼저 보고, 맞는 요청의 헤더 형식이 틀렸을 때만 400이다")
        void checksTokenBeforeHeaderFormat() throws Exception {
            mvc.perform(get("/station/log")
                            .with(gateway()
                                    .header(ModutaHeaders.INTERNAL_TOKEN, "wrong")
                                    .header(ModutaHeaders.TENANT_ID, "1")))
                    .andExpect(status().isUnauthorized());
            mvc.perform(get("/station/log")
                            .with(gateway()
                                    .header(ModutaHeaders.INTERNAL_TOKEN, "wrong")
                                    .header(ModutaHeaders.USER_ID, USER_ID)))
                    .andExpect(status().isUnauthorized());
            mvc.perform(get("/station/log").with(gateway().header(ModutaHeaders.TENANT_ID, "1")))
                    .andExpect(status().isBadRequest());
            mvc.perform(get("/station/log").with(gateway().header(ModutaHeaders.USER_ID, USER_ID)))
                    .andExpect(status().isBadRequest());
            mvc.perform(item("{\"name\":\"a\"}").with(integration().header(ModutaHeaders.TENANT_ID, "1")))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("규격 3.2 지역 서비스는 다른 지자체로 온 요청과 지자체 번호가 없는 요청을 거절한다")
        void rejectsOtherTenant() throws Exception {
            mvc.perform(get("/station/log").with(TrustedRequests.fromGateway().tenant(TestNumbers.DAEJEON)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("STN_TENANT_MISMATCH"));
            mvc.perform(get("/station/log").with(TrustedRequests.fromGateway())).andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("규격 3.2 본문의 지자체 번호가 X-Tenant-ID와 다르면 거절한다")
        void rejectsBodyOfOtherTenant() throws Exception {
            mvc.perform(item("{\"name\":\"a\",\"tenantId\":\"001\"}").with(integration()))
                    .andExpect(status().isOk());
            mvc.perform(item("{\"name\":\"a\",\"tenantId\":\"002\"}").with(integration()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("STN_TENANT_MISMATCH"));
        }

        @Test
        @DisplayName("설계 4.10 내부 API는 적어 둔 호출자만 받는다. Gateway도 적어 둔 API만 부르고, 호출자를 적지 않은 API는 모두 거절한다")
        void allowsOnlyListedCallers() throws Exception {
            mvc.perform(item("{\"name\":\"a\"}")
                            .with(TrustedRequests.fromService(ServiceModule.TENANT)
                                    .tenant(TestNumbers.SEOUL)))
                    .andExpect(status().isOk());
            mvc.perform(item("{\"name\":\"a\"}")
                            .with(TrustedRequests.fromService(ServiceModule.BILLING)
                                    .tenant(TestNumbers.SEOUL)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("STN_CALLER_NOT_ALLOWED"));
            mvc.perform(item("{\"name\":\"a\"}").with(gateway())).andExpect(status().isForbidden());
            mvc.perform(get("/internal/station/for-gateway").with(gateway())).andExpect(status().isOk());
            mvc.perform(get("/internal/station/for-gateway").with(integration()))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/internal/station/forgotten").with(gateway())).andExpect(status().isForbidden());
            mvc.perform(get("/internal/station/forgotten").with(integration())).andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("설계 4.10 상태 확인 경로만 토큰 없이 통과한다")
        void exemptsProbes() throws Exception {
            // 이 시험에는 Actuator가 없어 401이 아니라 404면 통과한 것이다
            mvc.perform(get("/actuator/health/readiness")).andExpect(status().isNotFound());
            mvc.perform(get("/actuator/prometheus")).andExpect(status().isNotFound());
            mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
            mvc.perform(get("/actuator/healthy")).andExpect(status().isUnauthorized());
            mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("요청한 사람")
    class RequestUser {

        @Test
        @DisplayName("규격 2.2 신뢰 헤더를 CurrentUser로 받는다")
        void readsCurrentUser() throws Exception {
            mvc.perform(get("/me/station/user")
                            .with(gateway()
                                    .user(UserRole.TENANT_MASTER, USER_ID)
                                    .userTenant(TestNumbers.SEOUL)
                                    .header(ModutaHeaders.SESSION_VERSION, "3")
                                    .header(ModutaHeaders.SESSION_ABSOLUTE_EXPIRES_AT, "2026-12-23T09:00:00+09:00")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.userId").value(USER_ID))
                    .andExpect(jsonPath("$.data.role").value("TENANT_MASTER"))
                    .andExpect(jsonPath("$.data.tenantId.value").value("001"))
                    .andExpect(jsonPath("$.data.sessionVersion").value(3));
        }

        @Test
        @DisplayName("설계 4.10 로그인하지 않은 요청은 401이고, Optional로 받으면 비어 있다")
        void distinguishesAnonymous() throws Exception {
            mvc.perform(get("/me/station/user").with(gateway()))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("STN_LOGIN_REQUIRED"));
            mvc.perform(get("/station/maybe-user").with(gateway()))
                    .andExpect(jsonPath("$.data").value(false));
            mvc.perform(get("/station/maybe-user").with(gateway().user(UserRole.CITIZEN, USER_ID)))
                    .andExpect(jsonPath("$.data").value(true));
        }

        @Test
        @DisplayName("규격 2.2 다른 서비스가 넣은 사용자 헤더는 믿지 않는다")
        void ignoresUserFromOtherService() throws Exception {
            mvc.perform(get("/station/maybe-user").with(integration().user(UserRole.ROOT, USER_ID)))
                    .andExpect(jsonPath("$.data").value(false));
        }

        @Test
        @DisplayName("규격 10장 멱등 키의 주체는 로그인한 사람이면 계정, 서비스면 배포 범위를 붙인 이름이다")
        void resolvesIdempotencyActor() throws Exception {
            mvc.perform(post("/admin/station/keys")
                            .with(gateway()
                                    .user(UserRole.TENANT_MASTER, USER_ID)
                                    .idempotencyKey("k1")))
                    .andExpect(jsonPath("$.data.value").value("k1"))
                    .andExpect(jsonPath("$.data.actor.type").value("USER"))
                    .andExpect(jsonPath("$.data.actor.id").value(USER_ID));
            mvc.perform(post("/internal/station/keys/7").with(integration().idempotencyKey("k1")))
                    .andExpect(jsonPath("$.data.actor.id").value("001.integration"))
                    .andExpect(jsonPath("$.data.tenantId.value").value("001"))
                    .andExpect(jsonPath("$.data.pathVariables.itemId").value("7"));
            mvc.perform(post("/internal/station/keys/7")
                            .with(TrustedRequests.fromService(ServiceModule.TENANT)
                                    .tenant(TestNumbers.SEOUL)
                                    .idempotencyKey("k1")))
                    .andExpect(jsonPath("$.data.actor.id").value("central.tenant"));
        }

        @Test
        @DisplayName("규격 10장 멱등 키가 없거나 80자를 넘으면 400이다")
        void rejectsBadIdempotencyKey() throws Exception {
            mvc.perform(post("/internal/station/keys/7").with(integration())).andExpect(status().isBadRequest());
            mvc.perform(post("/internal/station/keys/7").with(integration().idempotencyKey("k".repeat(81))))
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("로그")
    class LogFields {

        @Test
        @DisplayName("설계 7.9 받은 요청 번호를 그대로 쓰고 지자체·계정을 함께 남긴 뒤 지운다. 서비스 이름은 로그 형식이 남긴다")
        void fillsLogContext() throws Exception {
            mvc.perform(get("/station/log")
                            .with(gateway().user(UserRole.CITIZEN, USER_ID).header(ModutaHeaders.REQUEST_ID, "req-2")))
                    .andExpect(jsonPath("$.data.requestId").value("req-2"))
                    .andExpect(jsonPath("$.data.service").doesNotExist())
                    .andExpect(jsonPath("$.data.tenantId").value("001"))
                    .andExpect(jsonPath("$.data.userId").value(USER_ID));

            assertThat(MDC.get("requestId")).isNull();
        }

        @Test
        @DisplayName("설계 7.9 요청 번호가 없거나 로그에 남길 수 없는 글자면 새로 만든다")
        void makesRequestId() throws Exception {
            String uuid = "[0-9a-f-]{36}";
            mvc.perform(get("/station/log").with(gateway()))
                    .andExpect(jsonPath("$.data.requestId").value(matchesPattern(uuid)));
            mvc.perform(get("/station/log").with(gateway().header(ModutaHeaders.REQUEST_ID, "a b\n위조")))
                    .andExpect(jsonPath("$.data.requestId").value(matchesPattern(uuid)));
        }
    }
}
