package com.moduta.account;

import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.manualcheck.ReplayWithdrawalConfirmation;
import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.staff.StaffActor;
import com.moduta.common.event.outbox.Outbox;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-26 시민 탈퇴 결과 재확인 A1. 최초 확정과 충돌 건은 PostgreSQL에 직접 준비한다. */
class WithdrawalReplayIntegrationTest extends StaffIntegrationSupport {
    private static final String CONFIRMED = "2026-12-19T18:00:04+09:00";
    private static final String REASON = "청구 잠금 근거 대조";
    private static final String REF = "BIL-CASE-0193d4e7";

    @Autowired
    JsonMapper json;

    @Autowired
    ReplayWithdrawalConfirmation replay;

    @Autowired
    TransactionTemplate tx;

    @MockitoSpyBean
    Outbox outbox;

    StaffActor operator;
    StaffActor root;
    String member;
    String request;
    String check;

    @BeforeEach
    void confirmed() {
        operator = staff("ACCOUNT_OPERATOR", null, "운영하나");
        root = staff("ROOT", null, "최고관리");
        member = id();
        request = id();
        check = id();
        jdbc.sql("""
                INSERT INTO account(account_id,role_code,status,withdrawn_at)
                VALUES (?,'CITIZEN','WITHDRAWN',?::timestamptz)
                """).params(member, CONFIRMED).update();
        jdbc.sql("""
                INSERT INTO withdrawal_request(withdrawal_id,account_id,receipt_hash,receipt_expires_at,accepted_at,
                    is_forfeit_agreed,consent_scope,status,rental_lock,billing_lock,confirmed_at,first_deadline,first_retry_at)
                SELECT ?,?,?,t+interval '1 day',t-interval '8 seconds',true,'v1','CONFIRMED','APPROVED','APPROVED',
                    t,t,t+interval '2 minutes' FROM (SELECT ?::timestamptz AS t) times
                """).params(request, member, id(), CONFIRMED).update();
    }

    private void open() {
        jdbc.sql("""
                INSERT INTO manual_check(manual_check_id,kind,withdrawal_id,opened_by,opened_at)
                VALUES (?,'WITHDRAWAL_CONFLICT',?,?,clock_timestamp())
                """).params(check, request, root.id()).update();
    }

    private void assign(StaffActor target) {
        jdbc.sql("""
                UPDATE manual_check SET assignee_id=?,assigned_by=?,assigned_at=clock_timestamp(),assign_seq=assign_seq+1
                WHERE manual_check_id=?
                """).params(target.id(), root.id(), check).update();
    }

    private void assigned() {
        open();
        assign(operator);
    }

    private String region(String area) {
        String ref = id();
        String migration = id();
        jdbc.sql("INSERT INTO migration_agency(tenant_id,legacy_org_id) VALUES (?,?)")
                .params(area, migration)
                .update();
        jdbc.sql("INSERT INTO migration_scope(tenant_id,migration_id,legacy_org_id) VALUES (?,?,?)")
                .params(area, migration, migration)
                .update();
        jdbc.sql("""
                INSERT INTO migration_request(request_id,tenant_id,migration_id,first_result,status,closed_at,withdrawal_id)
                VALUES (?,?,?,'HELD','CLOSED',?::timestamptz,?)
                """).params(ref, area, migration, CONFIRMED, request).update();
        return ref;
    }

    private String body(String user, String ref, String reason) {
        return """
                {"userId":"%s","evidenceRef":"%s","reason":"%s"}
                """.formatted(user, ref, reason);
    }

    private ResultActions send(StaffActor actor, String origin, String body) throws Exception {
        return mvc.perform(post("/ops/account/withdrawals/{id}/confirm-replays", origin)
                .with(as(actor))
                .contentType("application/json")
                .content(body));
    }

    private ResultActions submit(String user) throws Exception {
        return send(operator, request, body(user, REF, REASON));
    }

    private void notFound(ResultActions response) throws Exception {
        response.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_NOT_FOUND"));
    }

    private void state(String expected) {
        assertThat(jdbc.sql("""
                SELECT concat_ws('/',status,last_result,close_reason,recheck_count) FROM manual_check
                WHERE manual_check_id=?
                """).param(check).query(String.class).single()).isEqualTo(expected);
    }

    private void audit(String result) {
        assertThat(jdbc.sql("""
                SELECT payload->>'reason' FROM outbox_event
                WHERE event_type='EV-ACC-06' AND message_key=payload->>'auditId'
                    AND payload->>'action'='WITHDRAWAL_CONFIRM_REPLAYED' AND payload->>'actorRole'='ACCOUNT_OPERATOR'
                    AND payload->>'actorId'=? AND payload->>'manualCheckId'=? AND payload->>'targetAccountId'=?
                    AND payload->>'result'=? AND payload->>'evidenceRef' IS NULL
                """)
                        .params(operator.id(), check, member, result)
                        .query(String.class)
                        .single())
                .isEqualTo(REASON);
    }

    private void noReplay() {
        assertThat(events("EV-ACC-04")).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM withdrawal_replay")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-26 A1 API-ACC-54 최초 확정 시각과 지역별 요청을 유지하고 공통 통지 번호로 이력을 남긴다")
    void splitRegions() throws Exception {
        assigned();
        String first = region("001");
        String second = region("002");
        String third = region("001");
        var result = submit(member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("REPLAYED"))
                .andExpect(jsonPath("$.data.withdrawalRequestId").value(request))
                .andExpect(jsonPath("$.data.confirmedAt").value(CONFIRMED))
                .andExpect(jsonPath("$.data.manualCheckId").value(check))
                .andExpect(jsonPath("$.data.manualCheckStatus").value("CLOSED"));
        String event = json.readTree(result.andReturn().getResponse().getContentAsByteArray())
                .at("/data/eventId")
                .asString();
        assertThat(jdbc.sql("""
                SELECT evidence_ref FROM withdrawal_replay r JOIN outbox_event o ON o.event_id=r.event_id
                WHERE r.withdrawal_id=? AND r.operator_id=? AND r.event_id=?::uuid
                    AND o.topic='central.account.withdrawal-confirmed' AND o.tenant_id IS NULL
                    AND o.payload->'accountRequestIds' IS NULL
                """)
                        .params(request, operator.id(), event)
                        .query(String.class)
                        .single())
                .isEqualTo(REF);
        assertThat(events("EV-ACC-04")).isEqualTo(3);
        assertThat(jdbc.sql("""
                SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-04' AND message_key=? AND payload->>'userId'=?
                    AND payload->>'withdrawalRequestId'=? AND payload->>'confirmedAt'=?
                """)
                        .params(member, member, request, CONFIRMED)
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
        assertThat(refs("001")).containsExactlyInAnyOrder(first, third);
        assertThat(refs("002")).containsExactly(second);
        audit("SUCCESS");
        state("CLOSED/REPLAYED/REPLAYED/1");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM withdrawal_request w JOIN account a ON a.account_id=w.account_id
                WHERE w.withdrawal_id=? AND w.status='CONFIRMED' AND w.confirmed_at=?::timestamptz
                    AND w.rental_lock='APPROVED' AND w.billing_lock='APPROVED' AND a.status='WITHDRAWN'
                    AND w.updated_at=w.created_at AND a.updated_at=a.created_at
                """).params(request, CONFIRMED).query(Integer.class).single())
                .isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isEqualTo(4);
    }

    private List<String> refs(String tenant) {
        return jdbc.sql("""
                SELECT jsonb_array_elements_text(payload->'accountRequestIds') FROM outbox_event
                WHERE tenant_id=? AND topic='central.account.withdrawal-confirmed-region-'||tenant_id
                """).param(tenant).query(String.class).list();
    }

    @Test
    @DisplayName("F-ACC-26 E2 회원 불일치면 보류하고 같은 건의 재대조에 성공하면 이관 없는 회원은 공통 통지만 보낸다")
    void heldThenReplay() throws Exception {
        assigned();
        submit(id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("HELD"))
                .andExpect(jsonPath("$.data.manualCheckId").value(check))
                .andExpect(jsonPath("$.data.manualCheckStatus").value("OPEN"))
                .andExpect(jsonPath("$.data.confirmedAt").value(nullValue()))
                .andExpect(jsonPath("$.data.eventId").value(nullValue()));
        state("OPEN/HELD/1");
        audit("HELD");
        noReplay();
        submit(member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("REPLAYED"));
        notFound(submit(member));
        state("CLOSED/REPLAYED/REPLAYED/2");
        audit("SUCCESS");
        assertThat(events("EV-ACC-04")).isOne();
        assertThat(events("EV-ACC-06")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-26 E3 없는 요청·미확정·미등록·미배정·다른 담당자의 건은 모두 같은 404다")
    void hidden(@Autowired Passwords passwords) throws Exception {
        String pending = id();
        String withdrawing = id();
        jdbc.sql("""
                INSERT INTO account(account_id,role_code,status,login_id,password_hash)
                VALUES (?,'CITIZEN','WITHDRAWING','member01',?)
                """).params(withdrawing, passwords.hash(id())).update();
        jdbc.sql("""
                INSERT INTO withdrawal_request(withdrawal_id,account_id,receipt_hash,receipt_expires_at,accepted_at,
                    is_forfeit_agreed,consent_scope,status,rental_lock,billing_lock,first_deadline,first_retry_at)
                VALUES (?,?,?,now()+interval '1 day',now(),true,'v1','PENDING','UNKNOWN','WAITING',now(),now()+interval '2 minutes')
                """).params(pending, withdrawing, id()).update();
        notFound(send(operator, id(), body(member, REF, REASON)));
        notFound(send(operator, pending, body(member, REF, REASON)));
        notFound(submit(member));
        open();
        notFound(submit(member));
        assign(staff("ACCOUNT_OPERATOR", null, "운영셋"));
        notFound(submit(member));
        send(root, request, body(member, REF, REASON)).andExpect(status().isForbidden());
        state("OPEN/0");
        noReplay();
        assertThat(events("EV-ACC-06")).isZero();
    }

    @Test
    @DisplayName("API-ACC-54 필수 문자열, 번호, 잠금 근거와 감사 사유를 저장 전에 검증한다")
    void validation() throws Exception {
        assigned();
        for (String input : List.of(
                "{}",
                body("invalid", REF, REASON),
                body(member, " ", REASON),
                body(member, "x".repeat(81), REASON),
                body(member, REF, "가".repeat(4)),
                body(member, REF, "  가가가가  "),
                body(member, REF, "가".repeat(201)),
                body(member, REF, "확정\\t대조 완료"),
                body(member, REF, "이름: 예시회원"),
                body(member, REF, "연락처 010-0000-0000"),
                body(member, REF, "회원 생년월일은 2000-01-01"),
                body(member, REF, "예시 test@example.invalid"),
                body(member, REF, "비밀번호: EXAMPLE"),
                body(member, REF, "토큰: EXAMPLE"),
                body(member, REF, "증표: EXAMPLE"),
                body(member, REF, REASON).replace("\"" + REF + "\"", "123"),
                body(member, REF, REASON).replace("\"" + REASON + "\"", "null"))) {
            send(operator, request, input)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        }
        send(operator, "invalid", body(member, REF, REASON)).andExpect(status().isBadRequest());
        noReplay();
        state("OPEN/0");
        assertThat(events("EV-ACC-06")).isZero();
        send(operator, request, body(id(), "x".repeat(80), "가".repeat(5))).andExpect(status().isOk());
        send(operator, request, body(member, "x", "가".repeat(200))).andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-ACC-26 A1 API-ACC-54 업무 사유의 앞뒤 공백을 제거한 뒤 감사 기록에 남긴다")
    void trimmedReason() throws Exception {
        assigned();
        send(operator, request, body(member, REF, "  " + REASON + "  "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("REPLAYED"));
        audit("SUCCESS");
    }

    @Test
    @DisplayName("F-ACC-26 E3 재배정 커밋을 기다린 종전 담당자는 재전송할 수 없다")
    void reassigned() throws Exception {
        assigned();
        var other = staff("ACCOUNT_OPERATOR", null, "운영둘");
        whileLocked(() -> assign(other));
        state("OPEN/0");
        noReplay();
        assertThat(events("EV-ACC-06")).isZero();
    }

    @Test
    @DisplayName("F-ACC-26 A1 동시 재전송은 한 번만 발행하고 잠금을 기다린 요청은 종결 뒤 404다")
    void concurrent() throws Exception {
        assigned();
        whileLocked(() -> replay.execute(operator, request, member, REF, REASON));
        state("CLOSED/REPLAYED/REPLAYED/1");
        assertThat(events("EV-ACC-04")).isOne();
        assertThat(events("EV-ACC-06")).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM withdrawal_replay")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    private void whileLocked(Runnable change) throws Exception {
        try (var worker = Executors.newSingleThreadExecutor()) {
            var waiting = tx.execute(status -> {
                change.run();
                var response = worker.submit(() -> submit(member));
                org.awaitility.Awaitility.await()
                        .pollInSameThread()
                        .atMost(10, TimeUnit.SECONDS)
                        .until(() -> jdbc.sql("""
                                SELECT EXISTS (SELECT FROM pg_locks
                                    WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                                """).query(Boolean.class).single());
                return response;
            });
            notFound(Objects.requireNonNull(waiting).get(15, TimeUnit.SECONDS));
        }
    }

    @Test
    @DisplayName("F-ACC-26 A1 마지막 감사 기록 실패 시 재전송 이력·종결·공통 및 지역 아웃박스가 모두 롤백된다")
    void rollback() {
        assigned();
        region("001");
        doThrow(new IllegalStateException("audit failed"))
                .when(outbox)
                .add(argThat(event -> event.topic().equals("audit-recorded")));
        assertThatThrownBy(() -> replay.execute(operator, request, member, REF, REASON))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("audit failed");
        noReplay();
        state("OPEN/0");
        assertThat(events("EV-ACC-06")).isZero();
    }
}
