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
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.consent.BlockWithdrawnConsent;
import com.moduta.policy.application.consent.CountExpiredWithdrawals;
import com.moduta.policy.application.consent.PresentConsent;
import com.moduta.policy.application.consent.RecordConsent;
import com.moduta.policy.application.terms.TermsChanges;
import com.moduta.policy.infra.client.TenantClient;
import com.moduta.policy.infra.event.consume.SignupConsentCleanupRequestedHandler;
import com.moduta.policy.infra.event.consume.WithdrawalConfirmedHandler;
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
    WithdrawalConfirmedHandler confirmed;

    @Autowired
    BlockWithdrawnConsent block;

    @Autowired
    RecordConsent record;

    @Autowired
    CountExpiredWithdrawals expired;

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

    private static final OffsetDateTime CONFIRMED = OffsetDateTime.parse("2026-12-19T18:00:04.123456+09:00");

    private EventEnvelope confirmation(String account, String request, OffsetDateTime at) {
        return new EventEnvelope(
                UUID.randomUUID(),
                "EV-ACC-04",
                1,
                OffsetDateTime.now(ZoneOffset.UTC),
                null,
                json.valueToTree(
                        Map.of("userId", account, "withdrawalRequestId", request, "confirmedAt", at.toString())));
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }

    private void assertIntact(String signup) {
        assertThat(jdbc.sql("""
                SELECT count(*) FROM consent_request r JOIN consent_choice c USING(signup_request_id)
                WHERE signup_request_id=? AND status='RECORDED' AND input_hash IS NOT NULL AND agreed_at IS NOT NULL
                  AND presentation_id IS NOT NULL AND is_agreed AND item_code='TERMS_OF_SERVICE'
                """).param(signup).query(Integer.class).single()).isOne();
        assertThat(count("SELECT count(*) FROM withdrawal_cleanup")).isZero();
        assertThat(count("SELECT count(*) FROM retained_evidence")).isZero();
    }

    @Test
    @DisplayName("F-POL-15 EV-ACC-04 뒤 동의 원본을 유지하고 재확인·새 신청과 늦은 EV-ACC-01을 모두 차단한다")
    void confirmationOnlyBlocks() throws Exception {
        var original = request("old", "first");
        var delayed = request("old", "late");
        submit(original).andExpect(status().isOk());
        history("old").andExpect(jsonPath("$.data[0].signupRequestId").value("first"));

        confirmed.handle(confirmation("old", "w", CONFIRMED));
        history("old").andExpect(jsonPath("$.data").isEmpty());
        withdrawn(original);
        withdrawn(delayed);
        var late = cleanupEvent(original);
        cleanup.handle(late);
        cleanup.handle(late);
        cleanup.handle(cleanupEvent(delayed));
        assertThat(count("SELECT count(*) FROM consent_request WHERE account_id='old'"))
                .isOne();
        assertIntact("first");

        var rejoined = request("new", "rejoined");
        submit(rejoined).andExpect(status().isOk());
        confirmed.handle(confirmation("old", "w", CONFIRMED));
        cleanup.handle(cleanupEvent(original));
        history("new").andExpect(jsonPath("$.data[0].signupRequestId").value("rejoined"));
        mvc.perform(get("/policy/documents/{id}", original.choices().getFirst().versionId())
                        .with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.body").value("가입 약관"));
        assertIntact("first");
    }

    @Test
    @DisplayName("F-POL-09·15 중복 선택이 있어도 차단 뒤에는 목록 오류보다 탈퇴를 우선한다")
    void withdrawalPrecedesDuplicateChoice() throws Exception {
        var command = request("old", "first");
        var choice = command.choices().getFirst();
        var duplicate = new RecordConsent.Command(
                command.flowType(),
                command.flowId(),
                command.presentationId(),
                command.signupRequestId(),
                command.accountId(),
                List.of(choice, choice));
        submit(duplicate)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_PRESENTATION_MISMATCH"));
        confirmed.handle(confirmation("old", "w", CONFIRMED));
        withdrawn(duplicate);
    }

    @Test
    @DisplayName("F-POL-15·12 차단 커밋과 겹치는 EV-ACC-01은 잠금 해제 뒤 기존 선택을 그대로 둔다")
    void lateCleanupWaitsForBlock() throws Exception {
        var original = request("old", "first");
        submit(original).andExpect(status().isOk());
        var event = cleanupEvent(original);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var result = tx.execute(status -> {
                block.execute("old", "w", CONFIRMED);
                var pending = worker.submit(() -> cleanup.handle(event));
                awaitMemberLock();
                return pending;
            });
            Objects.requireNonNull(result).get(15, TimeUnit.SECONDS);
        }
        assertIntact("first");
        withdrawn(original);
    }

    @Test
    @DisplayName("F-POL-15 E1 동의보다 먼저 온 동일 봉투와 새 번호 재전송 두 건을 한 회원의 최초 확정으로 처리한다")
    void concurrentReplaysKeepOriginal() throws Exception {
        var event = confirmation("old", "w", CONFIRMED);
        var outcomes = ConcurrentCalls.together(
                () -> {
                    confirmed.handle(event);
                    return true;
                },
                () -> {
                    confirmed.handle(confirmation("old", "w", CONFIRMED.withOffsetSameInstant(ZoneOffset.UTC)));
                    return true;
                });
        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        confirmed.handle(event);
        assertThat(count("SELECT count(*) FROM processed_event WHERE event_type='EV-ACC-04'"))
                .isEqualTo(2);
        assertThat(jdbc.sql("""
                SELECT confirmed_at FROM withdrawal_block WHERE withdrawal_id='w' AND block_key=member_guard_key('old')
                """).query(OffsetDateTime.class).single().toInstant())
                .isEqualTo(CONFIRMED.toInstant());
        withdrawn(request("old", "first"));
        assertThat(count("SELECT count(*) FROM consent_request")).isZero();
    }

    @Test
    @DisplayName("F-POL-15 E2 요청·회원·시각 충돌은 처리 이력까지 롤백하고 최초 값으로 재전송하면 성공한다")
    void conflictRequiresOriginal() throws Exception {
        submit(request("other", "another")).andExpect(status().isOk());
        confirmed.handle(confirmation("old", "w", CONFIRMED));
        for (var conflict : List.of(
                confirmation("old", "new-w", CONFIRMED),
                confirmation("other", "w", CONFIRMED),
                confirmation("old", "w", CONFIRMED.plusSeconds(1)))) {
            assertThatThrownBy(() -> confirmed.handle(conflict))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("원본 대조");
        }
        assertThat(count("SELECT count(*) FROM processed_event WHERE event_type='EV-ACC-04'"))
                .isOne();
        confirmed.handle(confirmation("old", "w", CONFIRMED));
        assertThat(count("SELECT count(*) FROM withdrawal_block")).isOne();
        assertThat(count("SELECT count(*) FROM processed_event WHERE event_type='EV-ACC-04'"))
                .isEqualTo(2);
        history("other").andExpect(jsonPath("$.data[0].signupRequestId").value("another"));
        assertIntact("another");
    }

    @Test
    @DisplayName("F-POL-15 E2 공통 형식이 아닌 지역 통지와 필수 값 누락·오류는 처리 완료로 남기지 않는다")
    void rejectsMalformedConfirmation() {
        var valid = confirmation("old", "w", CONFIRMED);
        for (var event : List.of(
                new EventEnvelope(valid.eventId(), "EV-ACC-04", 1, valid.occurredAt(), "001", valid.payload()),
                new EventEnvelope(
                        UUID.randomUUID(),
                        "EV-ACC-04",
                        1,
                        valid.occurredAt(),
                        null,
                        json.valueToTree(Map.of(
                                "userId",
                                "old",
                                "withdrawalRequestId",
                                "w",
                                "confirmedAt",
                                CONFIRMED.toString(),
                                "accountRequestIds",
                                List.of("regional")))),
                confirmation(" ", "w", CONFIRMED),
                confirmation("old", "x".repeat(41), CONFIRMED),
                new EventEnvelope(
                        UUID.randomUUID(),
                        "EV-ACC-04",
                        1,
                        valid.occurredAt(),
                        null,
                        json.valueToTree(Map.of("userId", "old", "withdrawalRequestId", "w"))),
                new EventEnvelope(
                        UUID.randomUUID(),
                        "EV-ACC-04",
                        1,
                        valid.occurredAt(),
                        null,
                        json.valueToTree(Map.of("userId", "old", "withdrawalRequestId", "w", "confirmedAt", "bad"))))) {
            assertThatThrownBy(() -> confirmed.handle(event)).isInstanceOf(UnreadableEventException.class);
        }
        assertThat(count("SELECT count(*) FROM processed_event WHERE event_type='EV-ACC-04'"))
                .isZero();
        assertThat(count("SELECT count(*) FROM withdrawal_block")).isZero();
    }

    @Test
    @DisplayName("F-POL-15 기존 정리 SQL로도 차단 뒤 동의 원본을 지우거나 새 정리 표식을 만들 수 없다")
    void protectsOriginalAtDatabase() throws Exception {
        submit(request("old", "first")).andExpect(status().isOk());
        confirmed.handle(confirmation("old", "w", CONFIRMED));
        for (var sql : List.of(
                "DELETE FROM consent_choice WHERE signup_request_id='first'",
                "DELETE FROM consent_request WHERE signup_request_id='first'",
                "INSERT INTO consent_request(signup_request_id,account_id,status,cleared_at) VALUES ('later','old','CLEARED',now())",
                "INSERT INTO withdrawal_cleanup(withdrawal_id,account_id,confirmed_at,status) VALUES ('x','old',now(),'PURGED')",
                "INSERT INTO withdrawal_cleanup(withdrawal_id,account_id,confirmed_at,status) VALUES ('w','other',now(),'PURGED')")) {
            assertThatThrownBy(() -> jdbc.sql(sql).update())
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasStackTraceContaining("withdrawal on hold");
        }
        assertIntact("first");
    }

    @Test
    @DisplayName("F-POL-15 동의가 회원 잠금을 먼저 잡으면 확정 수신은 커밋을 기다린 뒤 원본을 보존하고 차단한다")
    void recordBeforeConfirmation() throws Exception {
        var original = request("old", "first");
        var event = confirmation("old", "w", CONFIRMED);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var result = tx.execute(status -> {
                record.execute(original);
                var pending = worker.submit(() -> confirmed.handle(event));
                awaitMemberLock();
                return pending;
            });
            Objects.requireNonNull(result).get(15, TimeUnit.SECONDS);
        }
        withdrawn(original);
        history("old").andExpect(jsonPath("$.data").isEmpty());
        assertIntact("first");
    }

    @Test
    @DisplayName("F-POL-15 차단이 먼저면 잠금 뒤에 재확인과 새 동의 기록을 거절한다")
    void confirmationBeforeRecord() throws Exception {
        var original = request("old", "first");
        submit(original).andExpect(status().isOk());
        for (var command : List.of(original, request("old", "late"))) {
            try (var worker = Executors.newSingleThreadExecutor()) {
                var result = tx.execute(status -> {
                    block.execute("old", "w", CONFIRMED);
                    var pending = worker.submit(() -> submit(command));
                    awaitMemberLock();
                    return pending;
                });
                Objects.requireNonNull(result)
                        .get(15, TimeUnit.SECONDS)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("POL_MEMBER_WITHDRAWN"));
            }
        }
        assertIntact("first");
    }

    private void awaitMemberLock() {
        await().pollInSameThread()
                .atMost(10, TimeUnit.SECONDS)
                .until(() -> jdbc.sql("""
                SELECT EXISTS (SELECT FROM pg_locks WHERE locktype='advisory'
                    AND NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                """).query(Boolean.class).single());
    }

    @Test
    @DisplayName("F-POL-15 기존 정리 표식도 대조하고 만료 직전·정각·다음 날 재점검은 상태와 건수를 바꾸지 않는다")
    void readOnlyExpiry() {
        separate();
        var row = jdbc.sql("SELECT confirmed_at,expires_at FROM withdrawal_cleanup")
                .query()
                .singleRow();
        var at = jdbc.sql("SELECT confirmed_at FROM withdrawal_cleanup")
                .query(OffsetDateTime.class)
                .single();
        var end = jdbc.sql("SELECT expires_at FROM withdrawal_cleanup")
                .query(OffsetDateTime.class)
                .single();
        confirmed.handle(confirmation("old", "withdrawal", at));
        assertThatThrownBy(() -> confirmed.handle(confirmation("other", "withdrawal", at)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(count("SELECT count(*) FROM withdrawal_block")).isZero();
        assertThat(expired.execute(end.minusNanos(1000))).isZero();
        assertThat(expired.execute(end.minusNanos(1))).isZero();
        assertThat(expired.execute(end)).isOne();
        assertThat(expired.execute(end)).isOne();
        assertThat(expired.execute(end.plusDays(1))).isOne();
        assertThat(jdbc.sql(
                                "SELECT confirmed_at,expires_at FROM withdrawal_cleanup WHERE status='SEPARATED' AND purged_at IS NULL AND purged_count IS NULL")
                        .query()
                        .singleRow())
                .isEqualTo(row);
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
