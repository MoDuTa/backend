package com.moduta.policy.infra.event.consume;

import static com.moduta.policy.domain.PolicyError.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.consent.PresentConsent;
import com.moduta.policy.application.consent.RecordConsent;
import com.moduta.policy.application.terms.TermsChanges;
import com.moduta.policy.infra.client.TenantClient;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-12 미완료 가입 동의 정리와 F-POL-09 지연 기록의 경계 */
@IntegrationTest
@SpringBootTest
class SignupConsentCleanupRequestedHandlerTest {
    @Autowired
    SignupConsentCleanupRequestedHandler handler;

    @Autowired
    JsonMapper json;

    @MockitoSpyBean
    JdbcClient jdbc;

    @Autowired
    TermsChanges terms;

    @Autowired
    PresentConsent present;

    @Autowired
    RecordConsent consent;

    @MockitoBean
    TenantClient tenant;

    @BeforeEach
    void start() {
        terms.execute(
                new TermsChanges.Command("REGISTER", null, null, null, null, null, "원문", "첫 약관", List.of()),
                "admin",
                true);
        when(tenant.active()).thenReturn(ApiResponse.of(new TenantClient.Selection(0, List.of(), Instant.now())));
    }

    private RecordConsent.Command command(String flowType, String request) {
        var list = present.execute(new PresentConsent.Flow(flowType, request));
        var choice = new RecordConsent.Choice(list.documents().getFirst().versionId(), "TERMS_OF_SERVICE", true);
        return new RecordConsent.Command(flowType, request, list.presentationId(), request, "member", List.of(choice));
    }

    private EventEnvelope cleanup(String member, RecordConsent.Command request) {
        return new EventEnvelope(
                UUID.randomUUID(),
                "EV-ACC-01",
                1,
                OffsetDateTime.now(java.time.ZoneOffset.UTC),
                null,
                json.valueToTree(Map.of(
                        "userId",
                        member,
                        "signupRequestId",
                        request.signupRequestId(),
                        "flowType",
                        request.flowType(),
                        "reason",
                        "STALE")));
    }

    private void assertCleared(RecordConsent.Command request) {
        assertThat(jdbc.sql("""
                        SELECT count(*) FROM consent_request
                        WHERE signup_request_id=? AND account_id=? AND status='CLEARED' AND cleared_at IS NOT NULL
                          AND presentation_id IS NULL AND input_hash IS NULL AND agreed_at IS NULL
                        """)
                        .params(request.signupRequestId(), request.accountId())
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThatThrownBy(() -> consent.execute(request))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_CONSENT_CLEARED));
    }

    @Test
    @DisplayName("F-POL-12 다른 회원의 정리가 선도착한 신청은 해당 회원의 정리 완료로 응답하지 않는다")
    void conflictingOwnerAfterEarlyCleanup() {
        var request = command("PHONE", "conflict");
        handler.handle(cleanup("stranger", request));

        assertThatThrownBy(() -> consent.execute(request))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_CONSENT_INPUT_CONFLICT));
        assertThat(jdbc.sql("SELECT account_id FROM consent_request WHERE status='CLEARED'")
                        .query(String.class)
                        .single())
                .isEqualTo("stranger");
    }

    @Test
    @DisplayName("F-POL-12 선택 삭제 뒤 정리 실패 시 이벤트 처리 이력과 삭제를 되돌리고 같은 이벤트를 재처리한다")
    void retriesAfterRollback() {
        var request = command("PHONE", "retry");
        var saved = consent.execute(request);
        var event = cleanup("member", request);
        doThrow(new DataAccessResourceFailureException("offline"))
                .doCallRealMethod()
                .when(jdbc)
                .sql(startsWith("UPDATE consent_request SET status='CLEARED'"));

        assertThatThrownBy(() -> handler.handle(event)).isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(processed()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM consent_choice")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(consent.execute(request)).isEqualTo(saved);

        handler.handle(event);
        assertThat(processed()).isOne();
        assertCleared(request);
    }

    private int processed() {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_type='EV-ACC-01'")
                .query(Integer.class)
                .single();
    }

    @Test
    @DisplayName("F-POL-12 같은 이벤트와 새 번호로 재발행한 정리는 해당 신청의 동의만 지우고 재기록을 막는다")
    void clearsOnlyRequestedConsentOnce() {
        var request = command("PHONE", "expired");
        var other = command("PHONE", "other");
        consent.execute(request);
        var retained = consent.execute(other);
        var event = cleanup("member", request);

        handler.handle(event);
        handler.handle(event);
        assertThat(processed()).isOne();
        handler.handle(cleanup("member", request));

        assertThat(processed()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT signup_request_id FROM consent_choice")
                        .query(String.class)
                        .list())
                .containsExactly("other");
        assertCleared(request);
        assertThat(consent.execute(other)).isEqualTo(retained);
    }

    @Test
    @DisplayName("F-POL-12 정리가 먼저 도착한 첫 로그인 신청은 뒤늦은 동의 기록을 거절한다")
    void blocksDelayedConsent() {
        var request = command("FIRST_LOGIN", "early");
        handler.handle(cleanup("member", request));

        assertCleared(request);
        assertThat(processed()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM consent_choice")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-POL-12 신청 번호가 같아도 회원이 다르면 기존 응답과 선택을 보존한다")
    void preservesMismatchedOwner() {
        var request = command("PHONE", "request");
        var saved = consent.execute(request);
        handler.handle(cleanup("stranger", request));

        assertThat(processed()).isOne();
        assertThat(consent.execute(request)).isEqualTo(saved);
        assertThat(jdbc.sql("SELECT signup_request_id FROM consent_choice")
                        .query(String.class)
                        .list())
                .containsExactly("request");
    }

    @Test
    @DisplayName("F-POL-12 탈퇴 정리 뒤 도착한 정리 요청은 회원 식별값을 다시 남기지 않는다")
    void neverRestoresWithdrawnMember() {
        var request = command("PHONE", "late");
        consent.execute(request);
        jdbc.sql("""
                INSERT INTO withdrawal_cleanup(withdrawal_id,account_id,confirmed_at,status,retention_basis,expires_at)
                VALUES ('withdrawal','member',now(),'SEPARATED','test',now()+interval '1 hour')
                """).update();
        handler.handle(cleanup("member", request));

        assertThat(processed()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM consent_request")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThatThrownBy(() -> consent.execute(request))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_MEMBER_WITHDRAWN));
    }

    @Test
    @DisplayName("F-POL-12 회원이 비어 있는 정리 요청은 처리 이력과 정리 표식을 남기지 않는다")
    void rollsBackMalformedEvent() {
        var event = cleanup("", command("PHONE", "invalid"));
        assertThatThrownBy(() -> handler.handle(event)).isInstanceOf(UnreadableEventException.class);

        assertThat(processed()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM consent_request")
                        .query(Integer.class)
                        .single())
                .isZero();
    }
}
