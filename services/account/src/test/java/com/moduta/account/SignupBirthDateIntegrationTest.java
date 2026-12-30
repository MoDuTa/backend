package com.moduta.account;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.signup.SignupCitizen;
import com.moduta.account.domain.AccountInputs;
import com.moduta.account.domain.PersonalData;
import com.moduta.account.infra.client.PolicyClient;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.RedisTestConfiguration;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-01 시민 전화번호 회원가입 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(RedisTestConfiguration.class)
class SignupBirthDateIntegrationTest {
    private static final String PHONE = "01000000001";
    private final String proof = UUID.randomUUID().toString();
    private final String password = "New!1x" + UUID.randomUUID();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    PersonalData data;

    @MockitoSpyBean
    Clock clock;

    @MockitoBean
    PolicyClient policy;

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        CitizenSignupIntegrationTest.keys(registry);
    }

    private void issueProofAt(Instant now) {
        doReturn(now).when(clock).instant();
        jdbc.sql("""
                INSERT INTO signup_proof(proof_hash,proof_type,status,subject_key,flow_id,created_at,expires_at)
                VALUES (?,'PHONE','ISSUED',?,'flow',?,?)
                """)
                .params(
                        AccountInputs.digest(proof), data.digest("phone", data.version("phone"), PHONE),
                        Timestamp.from(now), Timestamp.from(now.plusSeconds(1800)))
                .update();
        when(policy.record(any())).thenAnswer(call -> {
            PolicyClient.Request request = call.getArgument(0);
            return ApiResponse.of(new PolicyClient.Recorded(
                    request.signupRequestId(), request.accountId(), "RECORDED", clock.instant()));
        });
    }

    private ResultActions submit(String date) throws Exception {
        var consent = new SignupCitizen.Consent(
                "PHONE", "flow", "show", List.of(new PolicyClient.Choice("version", "TERMS_OF_SERVICE", true)));
        var request = new SignupCitizen.Command(proof, PHONE, "Demo001", password, "테스트", date, consent);
        return mvc.perform(post("/account/signups/phone")
                .with(fromGateway())
                .contentType("application/json")
                .content(json.writeValueAsString(request)));
    }

    @Test
    @DisplayName("F-ACC-01 E8 API-ACC-04 미래 날짜를 거절해도 같은 증표로 한국 시간 자정부터 윤일에 가입할 수 있다")
    void permitsLeapDayAtSeoulMidnightWithoutConsumingProofOnRejection() throws Exception {
        Instant midnight = Instant.parse("2028-02-28T15:00:00Z");
        issueProofAt(midnight.minusSeconds(1));
        for (String date : List.of("2028-02-29", "2099-01-01", "1900-02-29")) {
            submit(date)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        }
        verifyNoInteractions(policy);
        assertThat(jdbc.sql("SELECT status FROM signup_proof")
                        .query(String.class)
                        .single())
                .isEqualTo("ISSUED");
        assertThat(jdbc.sql("SELECT count(*) FROM account").query(Integer.class).single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM citizen_profile")
                        .query(Integer.class)
                        .single())
                .isZero();

        doReturn(midnight).when(clock).instant();
        submit("2028-02-29")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("COMPLETED"));
        verify(policy).record(any());
    }

    @Test
    @DisplayName("F-ACC-01 E8·A2 API-ACC-04 사용 중 증표에 미래 날짜를 제출하면 재시도 전에 입력 오류로 거절한다")
    void rejectsFutureDateBeforeResumingConsent() throws Exception {
        issueProofAt(clock.instant());
        doThrow(RemoteCallException.error("policy", 503, "POL_TEMPORARY_UNAVAILABLE"))
                .when(policy)
                .record(any());
        submit("2000-02-29")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("PENDING"));
        submit("9999-12-31")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        assertThat(jdbc.sql("SELECT status FROM signup_proof")
                        .query(String.class)
                        .single())
                .isEqualTo("IN_USE");
        verify(policy).record(any());
    }

    @Test
    @DisplayName("F-ACC-01 E8·A3 API-ACC-04 생년월일을 고쳐 재시도하고 완료 결과를 다시 받아도 동의는 중복 요청하지 않는다")
    void retriesWithCorrectedDateAndReplaysCompletion() throws Exception {
        issueProofAt(clock.instant());
        submit("9999-12-31")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        var completed = submit("2000-02-29")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("COMPLETED"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String userId = json.readTree(completed).at("/data/userId").asString();
        submit("9999-12-31")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        submit("2000-02-29")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(userId));
        verify(policy).record(any());
    }
}
