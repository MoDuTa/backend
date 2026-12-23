package com.moduta.policy;

import static com.moduta.common.web.testing.TrustedRequests.*;
import static com.moduta.policy.domain.PolicyError.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.consent.*;
import com.moduta.policy.application.terms.TermsChanges;
import com.moduta.policy.infra.client.TenantClient;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-05 플랫폼 약관과 F-POL-04·09 제시 목록 및 필수 동의 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class TermsConsentIntegrationTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    TermsChanges terms;

    @Autowired
    PresentConsent present;

    @Autowired
    RecordConsent consent;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    TenantClient tenant;

    private TermsChanges.Command initial() {
        return new TermsChanges.Command("REGISTER", null, null, null, null, null, "원문", "첫 약관", List.of());
    }

    private String start() {
        terms.execute(initial(), "admin", true);
        when(tenant.active()).thenReturn(ApiResponse.of(new TenantClient.Selection(0, List.of(), Instant.now())));
        return jdbc.sql("SELECT version_id FROM current_document")
                .query(String.class)
                .single();
    }

    @Test
    @DisplayName("F-POL-05 최초 등록은 즉시 시행하고 오직 감사 기록만 남기며 기준이 바뀐 저장은 거절한다")
    void first() {
        assertThat(terms.execute(initial(), "admin", false)).containsEntry("isImmediate", true);
        start();
        assertThat(jdbc.sql("SELECT event_type FROM outbox_event")
                        .query(String.class)
                        .single())
                .isEqualTo("EV-POL-02");
        assertThatThrownBy(() -> terms.execute(initial(), "admin", true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_BASE_CHANGED));
    }

    @Test
    @DisplayName("F-POL-05 불리한 변경은 30일 전에 고지하고 뒤 예약은 직접 확인해야 한다")
    void schedule() {
        var version = start();
        var now = Instant.now();
        var tooSoon = new TermsChanges.Command(
                "REGISTER", version, 1L, null, now.plus(Duration.ofDays(29)), "ADVERSE", "변경", "일부 변경", List.of());
        assertThat(terms.execute(tooSoon, "admin", false)).containsEntry("isSavable", false);
        assertThatThrownBy(() -> terms.execute(tooSoon, "admin", true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_SCHEDULE_INVALID));
        var next = new TermsChanges.Command(
                "REGISTER", version, 1L, null, now.plus(Duration.ofDays(35)), "ADVERSE", "변경", "일부 변경", List.of());
        terms.execute(next, "admin", true);
        var before = new TermsChanges.Command(
                "REGISTER", version, 2L, null, now.plus(Duration.ofDays(9)), "GENERAL", "먼저", "먼저 변경", List.of());
        assertThat(terms.execute(before, "admin", false)).containsEntry("isSavable", false);
        assertThatThrownBy(() -> terms.execute(before, "admin", true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_REVIEW_INCOMPLETE));
        assertThat(jdbc.sql("SELECT count(*) FROM notice_dispatch")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-POL-04 활성 목록이 불완전하거나 현재 정책이 없으면 일부만 제시하지 않는다")
    void missingLocal() {
        start();
        when(tenant.active())
                .thenReturn(ApiResponse.of(new TenantClient.Selection(1, List.of(), Instant.now())))
                .thenReturn(ApiResponse.of(
                        new TenantClient.Selection(1, List.of(new TenantClient.Local("001", "서울")), Instant.now())));
        for (int i = 0; i < 2; i++)
            assertThatThrownBy(() -> present.execute(new PresentConsent.Flow("PHONE", "flow")))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(POL_PRESENTATION_UNAVAILABLE));
        assertThat(jdbc.sql("SELECT count(*) FROM presentation")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    private RecordConsent.Command choice(String version, String id, boolean agreed) {
        return new RecordConsent.Command(
                "PHONE",
                "flow",
                id,
                "request",
                "account",
                List.of(new RecordConsent.Choice(version, "TERMS_OF_SERVICE", agreed)));
    }

    @Test
    @DisplayName("F-POL-09 최초 필수 거절, 같은 신청의 재조회와 입력 충돌을 구별한다")
    void replay() {
        String v = start();
        var list = present.execute(new PresentConsent.Flow("PHONE", "flow"));
        assertThat(list.documents()).hasSize(1);
        assertThat(list.expiresAt()).isEqualTo(list.presentedAt().plusSeconds(1800));
        var no = choice(v, list.presentationId(), false);
        var yes = choice(v, list.presentationId(), true);
        assertThatThrownBy(() -> consent.execute(no))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_REQUIRED_NOT_AGREED));
        var approved = consent.execute(yes);
        jdbc.sql("UPDATE presentation SET presented_at=now()-interval '1 hour',expires_at=now()-interval '30 minutes'")
                .update();
        assertThat(consent.execute(yes)).isEqualTo(approved);
        assertThatThrownBy(() -> consent.execute(no))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_CONSENT_INPUT_CONFLICT));
    }

    @Test
    @DisplayName("F-POL-01·05·06 공개 문서에 관리자 정보를 노출하지 않고 중앙 일반 관리자는 약관을 조회만 한다")
    void documentScopes() throws Exception {
        String version = start();
        mvc.perform(get("/policy/documents/{id}", version).with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.body").value("원문"))
                .andExpect(jsonPath("$.data.registeredBy").doesNotExist())
                .andExpect(jsonPath("$.data.changeNo").doesNotExist());
        var reader = fromGateway().user(UserRole.CENTRAL_GENERAL, "reader");
        mvc.perform(get("/central/policy/terms-versions/{id}", version).with(reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.registeredBy").value("admin"));
        mvc.perform(post("/central/policy/terms-changes")
                        .with(reader)
                        .header("Idempotency-Key", "unauthorized-change")
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(initial())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("POL_FORBIDDEN"));
    }

    @Test
    @DisplayName("F-POL-04·09 소셜 가입은 제시 목록 발급과 동의 저장, DB 제약에서 모두 거절한다")
    void rejectSocialSignup() throws Exception {
        String version = start();
        mvc.perform(post("/policy/signup-presentations")
                        .with(fromGateway())
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(new PresentConsent.Flow("SOCIAL", "flow"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POL_INVALID_INPUT"));
        var list = present.execute(new PresentConsent.Flow("PHONE", "flow"));
        var invalid = new RecordConsent.Command(
                "SOCIAL",
                "flow",
                list.presentationId(),
                "req",
                "account",
                List.of(new RecordConsent.Choice(version, "TERMS_OF_SERVICE", true)));
        assertThatThrownBy(() -> consent.execute(invalid))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_INVALID_INPUT));
        assertThatThrownBy(() -> jdbc.sql("UPDATE presentation SET flow_type='SOCIAL' WHERE presentation_id=?")
                        .param(list.presentationId())
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_presentation_flow_type");
    }

    @Test
    @DisplayName("F-POL-09 제시하지 않은 버전과 누락된 문서는 저장하지 않고 이관 첫 로그인 동의는 한 번만 기록한다")
    void firstLoginConsent() throws Exception {
        String version = start();
        var list = present.execute(new PresentConsent.Flow("FIRST_LOGIN", "flow"));
        var selected = new RecordConsent.Choice(version, "TERMS_OF_SERVICE", true);
        var wrong = new RecordConsent.Choice("other-version", "TERMS_OF_SERVICE", true);
        for (var choices : List.of(List.of(wrong), List.<RecordConsent.Choice>of(), List.of(selected, selected))) {
            var invalid = new RecordConsent.Command(
                    "FIRST_LOGIN", "flow", list.presentationId(), "request", "account", choices);
            assertThatThrownBy(() -> consent.execute(invalid))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(POL_PRESENTATION_MISMATCH));
        }
        var request = new RecordConsent.Command(
                "FIRST_LOGIN", "flow", list.presentationId(), "request", "account", List.of(selected));
        String path = "/internal/policy/signup-consents";
        var body = json.writeValueAsBytes(request);
        mvc.perform(post(path)
                        .with(fromService(ServiceModule.TENANT))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isForbidden());
        assertThat(jdbc.sql("SELECT count(*) FROM consent_request")
                        .query(Integer.class)
                        .single())
                .isZero();
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(path)
                            .with(fromService(ServiceModule.ACCOUNT))
                            .contentType("application/json")
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("RECORDED"))
                    .andExpect(jsonPath("$.data.signupRequestId").value("request"));
        }
        assertThat(jdbc.sql("SELECT version_id FROM consent_choice WHERE signup_request_id='request' AND is_agreed")
                        .query(String.class)
                        .list())
                .containsExactly(version);
    }
}
