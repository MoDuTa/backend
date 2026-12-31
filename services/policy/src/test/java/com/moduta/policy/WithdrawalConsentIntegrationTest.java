package com.moduta.policy;

import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.consent.PresentConsent;
import com.moduta.policy.application.consent.RecordConsent;
import com.moduta.policy.application.terms.TermsChanges;
import com.moduta.policy.infra.client.TenantClient;
import com.moduta.policy.infra.event.consume.SignupConsentCleanupRequestedHandler;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-15 탈퇴 회원 이력 정리와 만료 파기 중 기존 차단 표식과 F-POL-09·12의 경계 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class WithdrawalConsentIntegrationTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    TermsChanges terms;

    @Autowired
    PresentConsent present;

    @Autowired
    SignupConsentCleanupRequestedHandler cleanup;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @MockitoBean
    TenantClient tenant;

    @BeforeEach
    void prepare() {
        terms.execute(
                new TermsChanges.Command("REGISTER", null, null, null, null, null, "가입 약관", "최초", List.of()),
                "admin",
                true);
        when(tenant.active()).thenReturn(ApiResponse.of(new TenantClient.Selection(0, List.of(), Instant.now())));
    }

    private RecordConsent.Command request(String account, String signup) {
        var list = present.execute(new PresentConsent.Flow("PHONE", signup));
        var choice = new RecordConsent.Choice(list.documents().getFirst().versionId(), "TERMS_OF_SERVICE", true);
        return new RecordConsent.Command("PHONE", signup, list.presentationId(), signup, account, List.of(choice));
    }

    private ResultActions submit(RecordConsent.Command command) throws Exception {
        return mvc.perform(post("/internal/policy/signup-consents")
                .with(fromService(ServiceModule.ACCOUNT))
                .contentType("application/json")
                .content(json.writeValueAsBytes(command)));
    }

    private ResultActions history(String account) throws Exception {
        return mvc.perform(get("/me/policy/consents").with(fromGateway().user(UserRole.CITIZEN, account)))
                .andExpect(status().isOk());
    }

    private void withdrawn(RecordConsent.Command command) throws Exception {
        submit(command)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_MEMBER_WITHDRAWN"));
    }

    // EV-ACC-04 수신을 거치지 않는다. 합성 데이터의 기한은 기존 DB 제약을 충족하기 위한 값이다.
    private void separate() {
        jdbc.sql("""
                INSERT INTO withdrawal_cleanup(withdrawal_id,account_id,confirmed_at,status,retention_basis,expires_at)
                VALUES ('withdrawal','old',now(),'SEPARATED','test',now()+interval '1 hour')
                """).update();
    }

    @Test
    @DisplayName("F-POL-15·09 표식이 없으면 같은 입력에 최초 결과가 나오고 반영 뒤에는 재확인과 새 신청을 모두 막는다")
    void blocksRecheckAndNewRequestOnlyAfterCleanup() throws Exception {
        var original = request("old", "first");
        var delayed = request("old", "late");
        var saved = submit(original)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECORDED"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        submit(original)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECORDED"))
                .andExpect(jsonPath("$.data.agreedAt")
                        .value(json.readTree(saved).at("/data/agreedAt").asString()));
        history("old").andExpect(jsonPath("$.data[0].signupRequestId").value("first"));

        separate();

        withdrawn(original);
        withdrawn(delayed);
        history("old").andExpect(jsonPath("$.data").isEmpty());
        assertThat(jdbc.sql("SELECT signup_request_id FROM consent_choice")
                        .query(String.class)
                        .list())
                .isEmpty();
        mvc.perform(get("/policy/documents/{id}", original.choices().getFirst().versionId())
                        .with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.body").value("가입 약관"));
    }

    @Test
    @DisplayName("F-POL-12·15 미완료 정리는 신청 하나만 막고 파기 표식 뒤 늦은 EV-ACC-01은 옛 회원을 복원하지 않는다")
    void distinguishesApplicationCleanupFromMemberBlock() throws Exception {
        var first = request("old", "first");
        var next = request("old", "next");
        submit(first).andExpect(status().isOk());
        cleanup.handle(cleanupEvent(first));
        submit(first)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_CONSENT_CLEARED"));
        submit(next).andExpect(status().isOk());

        jdbc.sql("""
                INSERT INTO withdrawal_cleanup(withdrawal_id,account_id,confirmed_at,status)
                VALUES ('withdrawal','old',now(),'PURGED')
                """).update();
        assertThat(jdbc.sql("SELECT account_id IS NULL FROM withdrawal_cleanup")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        var rejoined = request("new", "rejoined");
        submit(rejoined).andExpect(status().isOk());
        var late = cleanupEvent(next);
        cleanup.handle(late);
        cleanup.handle(late);
        cleanup.handle(cleanupEvent(next));

        withdrawn(first);
        withdrawn(next);
        history("old").andExpect(jsonPath("$.data").isEmpty());
        history("new").andExpect(jsonPath("$.data[0].signupRequestId").value("rejoined"));
        assertThat(jdbc.sql("SELECT signup_request_id FROM consent_request")
                        .query(String.class)
                        .list())
                .containsExactly("rejoined");
    }

    private EventEnvelope cleanupEvent(RecordConsent.Command command) {
        return new EventEnvelope(
                UUID.randomUUID(),
                "EV-ACC-01",
                1,
                OffsetDateTime.now(ZoneOffset.UTC),
                null,
                json.valueToTree(Map.of(
                        "userId",
                        command.accountId(),
                        "signupRequestId",
                        command.signupRequestId(),
                        "flowType",
                        command.flowType(),
                        "reason",
                        "STALE")));
    }

    @Test
    @DisplayName("F-POL-15 E2 보존 근거와 만료 시각이 빠지면 정리도 롤백되고 표식을 다시 반영할 수 있다")
    void failedSeparationRestoresConsent() throws Exception {
        var original = request("old", "first");
        submit(original).andExpect(status().isOk());
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO withdrawal_cleanup(withdrawal_id,account_id,confirmed_at,status)
                VALUES ('withdrawal','old',now(),'SEPARATED')
                """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_withdrawal_cleanup_retention");
        history("old").andExpect(jsonPath("$.data[0].signupRequestId").value("first"));
        submit(original)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECORDED"));
        separate();
        withdrawn(original);
    }

    @Test
    @DisplayName("F-POL-15 같은 탈퇴 요청 번호로 다른 회원을 정리하려 하면 기본 키 충돌로 해당 회원의 동의 삭제도 취소된다")
    void conflictingWithdrawalIdRollsBackCleanupOfAnotherMember() throws Exception {
        separate();
        var other = request("other", "other-signup");
        submit(other).andExpect(status().isOk());

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO withdrawal_cleanup(withdrawal_id,account_id,confirmed_at,status,retention_basis,expires_at)
                VALUES ('withdrawal','other',now(),'SEPARATED','test',now()+interval '1 hour')
                """).update())
                .isInstanceOf(DuplicateKeyException.class)
                .hasStackTraceContaining("pk_withdrawal_cleanup");

        history("other").andExpect(jsonPath("$.data[0].signupRequestId").value("other-signup"));
        withdrawn(request("old", "late"));
    }

    @Test
    @DisplayName("F-POL-15·09 탈퇴 정리와 겹친 동의 재확인은 회원 잠금을 기다린 뒤 409를 반환한다")
    void recheckWaitsForWithdrawalCommit() throws Exception {
        var original = request("old", "first");
        submit(original).andExpect(status().isOk());
        try (var worker = Executors.newSingleThreadExecutor()) {
            var waiting = tx.execute(transaction -> {
                separate();
                var response = worker.submit(() -> submit(original));
                await().pollInSameThread()
                        .atMost(10, TimeUnit.SECONDS)
                        .until(() -> jdbc.sql("""
                        SELECT EXISTS (SELECT FROM pg_locks WHERE locktype='advisory'
                            AND NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                        """).query(Boolean.class).single());
                return response;
            });
            Objects.requireNonNull(waiting)
                    .get(15, TimeUnit.SECONDS)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("POL_MEMBER_WITHDRAWN"));
        }
        history("old").andExpect(jsonPath("$.data").isEmpty());
    }
}
