package com.moduta.mileage.application.rule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.rule.PayoutRuleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class PayoutRuleIntegrationTest {

    private static final String RULES_URL = "/central/mileage/rules";
    private static final String CENTRAL_MASTER_ID = "0193d4e7-1da0-7fa4-a501-000000000101";
    private static final String CENTRAL_GENERAL_ID = "0193d4e7-1da0-7fa4-a501-000000000102";

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    PayoutRuleRepository payoutRuleRepository;

    @Autowired
    SeedInitialPayoutRule seedInitialPayoutRule;

    @BeforeEach
    void setUp() {
        seedInitialPayoutRule.execute();
    }

    private static TrustedRequests centralMaster() {
        return TrustedRequests.fromGateway().user(UserRole.CENTRAL_MASTER, CENTRAL_MASTER_ID);
    }

    private static TrustedRequests centralGeneral() {
        return TrustedRequests.fromGateway().user(UserRole.CENTRAL_GENERAL, CENTRAL_GENERAL_ID);
    }

    @Test
    @DisplayName("F-MIL-01 A1 API-MIL-01 초기 시드 기준과 변경 이력을 커서로 조회하고 역할을 검증한다")
    void getsInitialRuleAndHistoryWithCursorAndRoleChecks() throws Exception {
        // 초기 시드 1건 조회(CENTRAL_GENERAL 허용)
        mvc.perform(get(RULES_URL).param("size", "20").with(centralGeneral()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.current.minPayout").value(10))
                .andExpect(jsonPath("$.data.current.maxPayout").value(300))
                .andExpect(jsonPath("$.data.current.rideLimit").value(300))
                .andExpect(jsonPath("$.data.current.dailyLimit").value(600))
                .andExpect(jsonPath("$.data.current.monthlyLimit").value(6000))
                .andExpect(jsonPath("$.data.history.length()").value(1))
                .andExpect(jsonPath("$.page.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.page.size").value(20));

        // 지자체 관리자·시민은 403 MIL_FORBIDDEN
        mvc.perform(get(RULES_URL)
                        .with(TrustedRequests.fromGateway()
                                .user(UserRole.TENANT_MASTER, "0193d4e7-1da0-7fa4-a501-000000000201")
                                .userTenant(TestNumbers.SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MIL_FORBIDDEN"));

        mvc.perform(get(RULES_URL)
                        .with(TrustedRequests.fromGateway()
                                .user(UserRole.CITIZEN, "0193d4e7-1da0-7fa4-a501-000000000301")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MIL_FORBIDDEN"));
    }

    @Test
    @DisplayName("F-MIL-01 API-MIL-02 새 지급 기준을 이력으로 저장하고 커서 페이지네이션·권한·범위 오류·동시 저장 충돌을 검증한다")
    void updatesPayoutRuleWithHistoryPaginationValidationAndConcurrency() throws Exception {
        PayoutRule initial = payoutRuleRepository.findLatest().orElseThrow();

        // 1) CENTRAL_GENERAL은 설정 불가(403 MIL_FORBIDDEN)
        String body = """
                {"minPayout":20,"maxPayout":200,"rideLimit":300,"dailyLimit":600,"monthlyLimit":6000,"changeReason":"실험 조정","expectedRuleId":"%s"}
                """.formatted(initial.getRuleId());
        mvc.perform(put(RULES_URL)
                        .with(centralGeneral())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MIL_FORBIDDEN"));

        // 2) E1 범위 위반(400 MIL_RULE_RANGE_INVALID)
        String invalidRange = """
                {"minPayout":10,"maxPayout":400,"rideLimit":300,"dailyLimit":600,"monthlyLimit":6000,"changeReason":null,"expectedRuleId":"%s"}
                """.formatted(initial.getRuleId());
        mvc.perform(put(RULES_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidRange))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_RULE_RANGE_INVALID"));

        // 3) 동시 저장 2건 → 정확히 1건 200, 1건 409 MIL_RULE_CHANGED
        var outcomes = ConcurrentCalls.twice(() -> mvc.perform(put(RULES_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn()
                .getResponse()
                .getStatus());

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(outcomes.stream().map(ConcurrentCalls.Outcome::value).toList())
                .containsExactlyInAnyOrder(200, 409);

        // 4) 이력 2건, size=1 커서 페이지네이션 검증
        MvcResult page1 = mvc.perform(get(RULES_URL).param("size", "1").with(centralMaster()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.current.minPayout").value(20))
                .andExpect(jsonPath("$.data.history.length()").value(1))
                .andExpect(jsonPath("$.data.history[0].minPayout").value(20))
                .andExpect(jsonPath("$.page.nextCursor").isString())
                .andReturn();
        JsonNode p1 = json.readTree(page1.getResponse().getContentAsString());
        String nextCursor = p1.path("page").path("nextCursor").asString();

        mvc.perform(get(RULES_URL)
                        .param("size", "1")
                        .param("cursor", nextCursor)
                        .with(centralMaster()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.current.minPayout").value(20))
                .andExpect(jsonPath("$.data.history.length()").value(1))
                .andExpect(jsonPath("$.data.history[0].minPayout").value(10))
                .andExpect(jsonPath("$.page.nextCursor").doesNotExist());
    }
}
