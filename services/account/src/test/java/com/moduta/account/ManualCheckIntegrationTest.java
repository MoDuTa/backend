package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.manualcheck.AssignManualCheck;
import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.staff.StaffActor;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-31 수동 확인 건 조회·배정. DB 인계 함수와 실제 운영 담당자 중지 경로를 사용한다. */
class ManualCheckIntegrationTest extends StaffIntegrationSupport {
    static final String PATH = "/ops/account/manual-checks";
    static final String NOTE = "Billing 경보 123 충돌 확인";
    static final String REASON = "업무 담당 변경";

    @Autowired
    JsonMapper json;

    @Autowired
    Passwords passwords;

    StaffActor root;
    StaffActor first;
    StaffActor second;

    @BeforeEach
    void accounts() {
        root = staff("ROOT", null, "최고관리");
        first = staff("ACCOUNT_OPERATOR", null, "운영하나");
        second = staff("ACCOUNT_OPERATOR", null, "운영둘");
    }

    record Origin(String request, String subject) {}

    private Origin withdrawal(boolean confirmed) {
        String subject = id();
        String request = id();
        if (confirmed) jdbc.sql("""
            INSERT INTO account(account_id,role_code,status,withdrawn_at)
            VALUES (?,'CITIZEN','WITHDRAWN',now())
            """).param(subject).update();
        else jdbc.sql("""
            INSERT INTO account(account_id,role_code,status,login_id,password_hash)
            VALUES (?,'CITIZEN','WITHDRAWING','member01',?)
            """).params(subject, passwords.hash(id())).update();
        jdbc.sql("""
            INSERT INTO withdrawal_request(withdrawal_id,account_id,receipt_hash,receipt_expires_at,accepted_at,
            is_forfeit_agreed,consent_scope,status,rental_lock,billing_lock,confirmed_at,check_count,first_deadline,first_retry_at)
            VALUES (?,?,?,now()+interval '1 day',now()-interval '1 hour',true,'노출 금지 동의 내용',?,
            'APPROVED',?,CASE WHEN ? THEN now() END,?,now(),now()+interval '2 minutes')
            """)
                .params(
                        request,
                        subject,
                        id(),
                        confirmed ? "CONFIRMED" : "PENDING",
                        confirmed ? "APPROVED" : "UNKNOWN",
                        confirmed,
                        confirmed ? 3 : 9)
                .update();
        return new Origin(request, subject);
    }

    private String handoff(Origin origin, boolean driver) {
        String check = id();
        String function = driver ? "handoff_driver_stop" : "handoff_withdrawal";
        assertThat(jdbc.sql("SELECT " + function + "(?,?::uuid,'central.account.ops-alert-requested','{}'::jsonb,?)")
                        .params(origin.request(), id(), check)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        return check;
    }

    private Origin driverStop() {
        var driver = staff("DRIVER", "001", "배송기사");
        var stop = id();
        jdbc.sql("UPDATE account SET status='STOPPING' WHERE account_id=?")
                .param(driver.id())
                .update();
        jdbc.sql("""
            INSERT INTO driver_stop_request(stop_id,tenant_id,driver_id,actor_id,status,reason,check_count,first_deadline)
            VALUES (?,'001',?,?,'PENDING','노출 금지 중지 사유',10,now())
            """)
                .params(stop, driver.id(), staff("TENANT_MASTER", "001", "관리자").id())
                .update();
        return new Origin(stop, driver.id());
    }

    private ResultActions read(StaffActor actor, String suffix) throws Exception {
        return mvc.perform(get(PATH + suffix).with(as(actor)));
    }

    private ResultActions open(StaffActor actor, String origin, String note) throws Exception {
        return mvc.perform(
                post(PATH).with(as(actor)).contentType("application/json").content("""
            {"withdrawalRequestId":"%s","note":"%s"}
            """.formatted(origin, note)));
    }

    private ResultActions putBody(StaffActor actor, String check, String body) throws Exception {
        return mvc.perform(put(PATH + "/" + check + "/assignment")
                .with(as(actor))
                .contentType("application/json")
                .content(body));
    }

    private ResultActions assign(String check, StaffActor target, long seq) throws Exception {
        return assign(check, target, seq, REASON);
    }

    private ResultActions assign(String check, StaffActor target, long seq, String reason) throws Exception {
        return putBody(root, check, """
            {"assigneeAccountId":%s,"expectedAssignSeq":%d,"reason":"%s"}
            """.formatted(target == null ? "null" : "\"" + target.id() + "\"", seq, reason));
    }

    private ResultActions stop(StaffActor target) throws Exception {
        return mvc.perform(post("/ops/account/operators/" + target.id() + "/stops")
                .with(as(root))
                .contentType("application/json")
                .content("{\"expectedStateVersion\":1}"));
    }

    private JsonNode response(ResultActions action) throws Exception {
        return json.readTree(action.andReturn().getResponse().getContentAsByteArray());
    }

    private String created(Origin origin) throws Exception {
        return response(open(root, origin.request(), NOTE)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.result").value("CREATED"))
                        .andExpect(jsonPath("$.data.assigneeAccountId").value(nullValue()))
                        .andExpect(jsonPath("$.data.assignSeq").value(0)))
                .at("/data/manualCheckId")
                .asString();
    }

    @Test
    @DisplayName("F-ACC-26 E3 API-ACC-75 확정 통지 충돌 건은 재확인 대신 재전송 대상이다")
    void cannotRecheckConflict() throws Exception {
        String check = created(withdrawal(true));
        assign(check, first, 0).andExpect(status().isOk());
        mvc.perform(post(PATH + "/{manualCheckId}/rechecks", check)
                        .with(as(first))
                        .header("Idempotency-Key", id())
                        .contentType("application/json")
                        .content("{\"reason\":\"확정 통지 충돌 확인\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_KIND_NOT_ALLOWED"));
    }

    @Test
    @DisplayName("F-ACC-31 기본 API-ACC-71·72 세 종류의 목록은 오래된 순이며 상세에만 원 요청의 최소 항목을 표시한다")
    void listAndDetails() throws Exception {
        var withdrawal = withdrawal(false);
        var pending = handoff(withdrawal, false);
        var stop = driverStop();
        var driver = handoff(stop, true);
        var confirmed = withdrawal(true);
        var conflict = created(confirmed);
        assign(driver, first, 0).andExpect(status().isOk());
        jdbc.sql(
                        "UPDATE manual_check SET recheck_count=2,last_result='UNKNOWN',last_checked_at=now() WHERE manual_check_id=?")
                .param(driver)
                .update();
        var page = response(read(root, "?size=2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].manualCheckId").value(contains(pending, driver)))
                .andExpect(jsonPath("$.data[1].tenantId").value("001"))
                .andExpect(jsonPath("$.data[1].assigneeLoginId").value("account_op_0001"))
                .andExpect(jsonPath("$.page.size").value(2)));
        assertThat(page.toString())
                .doesNotContain(
                        withdrawal.subject(), stop.subject(), "subjectAccountId", "note", "name", "phone", "노출 금지");
        String cursor = page.at("/page/nextCursor").asString();
        read(root, "?size=2&cursor=" + cursor)
                .andExpect(jsonPath("$.data[*].manualCheckId").value(contains(conflict)))
                .andExpect(jsonPath("$.page.nextCursor").value(nullValue()));
        read(first, "?cursor=" + cursor).andExpect(status().isBadRequest());
        read(root, "?kind=WITHDRAWAL_CONFLICT&isAssigned=false")
                .andExpect(jsonPath("$.data[*].manualCheckId").value(contains(conflict)))
                .andExpect(jsonPath("$.data[0].note").doesNotHaveJsonPath());
        read(root, "?isAssigned=true&assigneeAccountId=" + first.id())
                .andExpect(jsonPath("$.data[*].manualCheckId").value(contains(driver)));
        read(root, "/" + pending)
                .andExpect(jsonPath("$.data.subjectAccountId").value(withdrawal.subject()))
                .andExpect(jsonPath("$.data.originStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.billingLock").value("UNKNOWN"))
                .andExpect(jsonPath("$.data.rentalLock").value("APPROVED"))
                .andExpect(jsonPath("$.data.autoCheckCount").value(10))
                .andExpect(content().string(not(containsString("노출 금지"))));
        read(first, "/" + driver)
                .andExpect(jsonPath("$.data.subjectAccountId").value(stop.subject()))
                .andExpect(jsonPath("$.data.originRequestId").value(stop.request()))
                .andExpect(jsonPath("$.data.recheckCount").value(2))
                .andExpect(jsonPath("$.data.lastResult").value("UNKNOWN"))
                .andExpect(jsonPath("$.data.lastCheckedAt").value(endsWith("+09:00")))
                .andExpect(jsonPath("$.data.originAcceptedAt").value(endsWith("+09:00")))
                .andExpect(jsonPath("$.data.billingLock").value(nullValue()))
                .andExpect(jsonPath("$.data.autoCheckCount").value(10))
                .andExpect(content().string(not(containsString("노출 금지"))));
        read(root, "/" + conflict)
                .andExpect(jsonPath("$.data.subjectAccountId").value(confirmed.subject()))
                .andExpect(jsonPath("$.data.originConfirmedAt").value(endsWith("+09:00")))
                .andExpect(jsonPath("$.data.autoCheckCount").value(0))
                .andExpect(jsonPath("$.data.note").value(NOTE));
    }

    @Test
    @DisplayName("F-ACC-31 E1 운영 담당자는 임의 필터로 다른 건을 볼 수 없고 변경도 할 수 없다")
    void visibility() throws Exception {
        var origin = withdrawal(true);
        String mine = created(origin);
        String other = created(withdrawal(true));
        String empty = created(withdrawal(true));
        assign(mine, first, 0).andExpect(status().isOk());
        assign(other, second, 0).andExpect(status().isOk());
        read(first, "?isAssigned=false&assigneeAccountId=" + second.id())
                .andExpect(jsonPath("$.data[*].manualCheckId").value(contains(mine)));
        for (var check : List.of(other, empty, id()))
            read(first, "/" + check)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_NOT_FOUND"));
        assign(id(), first, 0)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_NOT_FOUND"));
        open(first, origin.request(), NOTE).andExpect(status().isForbidden());
        putBody(first, mine, """
            {"assigneeAccountId":null,"expectedAssignSeq":1,"reason":"본인 배정 해제"}
            """).andExpect(status().isForbidden());
        read(staff("BILLING_OPERATOR", null, "청구담당"), "").andExpect(status().isForbidden());
        jdbc.sql("DELETE FROM login_session WHERE account_id=?")
                .param(first.id())
                .update();
        read(first, "/" + mine).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("F-ACC-31 A1 같은 충돌은 최초 메모와 현재 배정을 반환하고 재전송으로 닫힌 뒤 새로 연다")
    void reopen() throws Exception {
        var origin = withdrawal(true);
        var check = created(origin);
        assign(check, first, 0).andExpect(status().isOk());
        open(root, origin.request(), "덮어쓰지 않을 메모")
                .andExpect(jsonPath("$.data.result").value("ALREADY_OPEN"))
                .andExpect(jsonPath("$.data.manualCheckId").value(check))
                .andExpect(jsonPath("$.data.assigneeAccountId").value(first.id()))
                .andExpect(jsonPath("$.data.assignSeq").value(1));
        read(first, "/" + check).andExpect(jsonPath("$.data.note").value(NOTE));
        assertThat(events("EV-ACC-06")).isEqualTo(2);
        jdbc.sql("""
            INSERT INTO withdrawal_replay(withdrawal_id,operator_id,evidence_ref,event_id)
            VALUES (?,?,'대조 완료',?::uuid)
            """).params(origin.request(), first.id(), id()).update();
        jdbc.sql("""
            UPDATE manual_check SET status='CLOSED',close_reason='REPLAYED',closed_at=now(),
            recheck_count=1,last_result='REPLAYED',last_checked_at=now() WHERE manual_check_id=?
            """).param(check).update();
        assertThat(created(origin)).isNotEqualTo(check);
        read(root, "").andExpect(jsonPath("$.data.length()").value(1));
        read(first, "?status=CLOSED")
                .andExpect(jsonPath("$.data[0].closeReason").value("REPLAYED"));
    }

    @Test
    @DisplayName("F-ACC-31 A2·E3 재시도와 동일 담당자는 순서를 유지하고 재배정·해제 때만 감사 기록이 늘어난다")
    void retryAndAudit() throws Exception {
        var origin = withdrawal(true);
        String check = created(origin);
        assign(check, null, 0).andExpect(jsonPath("$.data.result").value("UNCHANGED"));
        assign(check, first, 0)
                .andExpect(jsonPath("$.data.result").value("ASSIGNED"))
                .andExpect(jsonPath("$.data.assigneeLoginId").value("account_op_0001"))
                .andExpect(jsonPath("$.data.assignedAt").value(endsWith("+09:00")));
        for (int seq : List.of(0, 1))
            assign(check, first, seq)
                    .andExpect(jsonPath("$.data.result").value("UNCHANGED"))
                    .andExpect(jsonPath("$.data.assignSeq").value(1));
        assign(check, second, 1).andExpect(jsonPath("$.data.assignSeq").value(2));
        assign(check, second, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_ASSIGN_SEQ_MISMATCH"));
        read(first, "/" + check).andExpect(status().isNotFound());
        assign(check, null, 2)
                .andExpect(jsonPath("$.data.result").value("UNASSIGNED"))
                .andExpect(jsonPath("$.data.assignSeq").value(3))
                .andExpect(jsonPath("$.data.assigneeAccountId").value(nullValue()))
                .andExpect(jsonPath("$.data.assigneeLoginId").value(nullValue()));
        assign(check, null, 2).andExpect(jsonPath("$.data.result").value("UNCHANGED"));
        assertThat(jdbc.sql("""
            SELECT payload->>'reason' FROM outbox_event WHERE event_type='EV-ACC-06' AND message_key=payload->>'auditId'
              AND payload->>'actorId'=? AND payload->>'actorRole'='ROOT' AND payload->>'manualCheckId'=?
              AND payload->>'result'='SUCCESS' AND payload->>'action' IN ('MANUAL_CHECK_OPENED','MANUAL_CHECK_ASSIGNED')
            """).params(root.id(), check).query(String.class).list())
                .containsExactlyInAnyOrder(NOTE, REASON, REASON, REASON);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isEqualTo(4);
        assertThat(jdbc.sql("""
            SELECT w.status || '/' || a.status FROM withdrawal_request w JOIN account a ON a.account_id=w.account_id
            WHERE w.withdrawal_id=?
            """).param(origin.request()).query(String.class).single())
                .isEqualTo("CONFIRMED/WITHDRAWN");
    }

    @Test
    @DisplayName("F-ACC-31 E2 원 요청 확정으로 닫힌 건은 배정·해제와 같은 요청 재시도를 거절한다")
    void closed() throws Exception {
        var origin = driverStop();
        String check = handoff(origin, true);
        assign(check, first, 0).andExpect(status().isOk());
        jdbc.sql(
                        "UPDATE driver_stop_request SET status='CONFIRMED',confirmed_reason='TERMINATED' WHERE tenant_id='001' AND stop_id=?")
                .param(origin.request())
                .update();
        assign(check, first, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_CLOSED"));
        assign(check, null, 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_CLOSED"));
        read(first, "/" + check)
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.assignSeq").value(1))
                .andExpect(jsonPath("$.data.originStatus").value("CONFIRMED"));
        read(root, "").andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    @DisplayName("F-ACC-31 E4 중지된 담당자는 거절하고 다른 역할과 없는 계정은 같은 404로 응답한다")
    void ineligible() throws Exception {
        var check = created(withdrawal(true));
        stop(first).andExpect(status().isOk());
        assign(check, first, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_OPERATOR_NOT_ACTIVE"));
        assign(check, root, 0)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_NOT_FOUND"));
        putBody(root, check, """
            {"assigneeAccountId":"%s","expectedAssignSeq":0,"reason":"업무 배정 시도"}
            """.formatted(id()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_NOT_FOUND"));
        read(root, "/" + check).andExpect(jsonPath("$.data.assignSeq").value(0));
    }

    @Test
    @DisplayName("F-ACC-31 E5 없는 탈퇴 요청이나 처리 중인 탈퇴 요청으로 충돌 건을 만들지 않는다")
    void invalidOrigin() throws Exception {
        open(root, id(), NOTE)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_WITHDRAWAL_NOT_FOUND"));
        open(root, withdrawal(false).request(), NOTE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_WITHDRAWAL_NOT_CONFIRMED"));
        read(root, "").andExpect(jsonPath("$.data.length()").value(0));
        assertThat(events("EV-ACC-06")).isZero();
    }

    @Test
    @DisplayName("API-ACC-71·73·74 잘못된 조건과 사유, 해제 키 누락, 정수 외 순번을 거절한다")
    void invalidInput() throws Exception {
        for (var query : List.of(
                "size=0",
                "size=101",
                "kind=ALL",
                "status=PENDING",
                "cursor=bad",
                "isAssigned=1",
                "assigneeAccountId=bad"))
            read(root, "?" + query)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        var origin = withdrawal(true);
        for (var note : List.of("짧음", " ".repeat(6), "가".repeat(201), "연락처 010-0000-0000"))
            open(root, origin.request(), note).andExpect(status().isBadRequest());
        var check = created(origin);
        assign(check, first, 0).andExpect(status().isOk());
        putBody(root, check, """
            {"expectedAssignSeq":1,"reason":"누락은 해제 아님"}
            """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        for (var seq : List.of("-1", "1.0", "null", "true", "\"1\"", "99999999999999999999"))
            putBody(root, check, """
                {"assigneeAccountId":null,"expectedAssignSeq":%s,"reason":"정수 형식 확인"}
                """.formatted(seq)).andExpect(status().isBadRequest());
        putBody(root, check, """
            {"assigneeAccountId":null,"expectedAssignSeq":1,"reason":12345}
            """).andExpect(status().isBadRequest());
        read(first, "/" + check).andExpect(jsonPath("$.data.assignSeq").value(1));
    }

    private List<ResultActions> race(Callable<ResultActions> left, Callable<ResultActions> right) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return left.call();
            });
            var b = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return right.call();
            });
            return List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
    }

    @Test
    @DisplayName("F-ACC-31 A1 동시 충돌 등록은 같은 건과 먼저 등록한 메모를 돌려준다")
    void concurrentOpen() throws Exception {
        var origin = withdrawal(true);
        var pair = race(
                () -> open(root, origin.request(), NOTE), () -> open(root, origin.request(), "Billing 경보 두 번째 접수"));
        var a = response(pair.get(0).andExpect(status().isOk())).path("data");
        var b = response(pair.get(1).andExpect(status().isOk())).path("data");
        assertThat(List.of(a.path("result").asString(), b.path("result").asString()))
                .containsExactlyInAnyOrder("CREATED", "ALREADY_OPEN");
        assertThat(a.path("manualCheckId")).isEqualTo(b.path("manualCheckId"));
        read(root, "/" + a.path("manualCheckId").asString())
                .andExpect(jsonPath("$.data.note")
                        .value(a.path("result").asString().equals("CREATED") ? NOTE : "Billing 경보 두 번째 접수"));
        assertThat(events("EV-ACC-06")).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM manual_check")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-31 A2 API-ACC-74 잠금을 기다린 재시도도 커밋된 담당자 번호와 로그인 ID를 함께 반환한다")
    void waitingRetry(@Autowired TransactionTemplate tx, @Autowired AssignManualCheck assignment) throws Exception {
        String check = handoff(withdrawal(false), false);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var retry = tx.execute(status -> {
                var initial = assignment.execute(root, check, first.id(), 0, REASON);
                assertThat(initial.result()).isEqualTo("ASSIGNED");
                var pending = worker.submit(() -> assign(check, first, 0));
                // 두 번째 요청이 이 트랜잭션의 잠금을 기다리는 동안에만 첫 배정을 커밋한다.
                org.awaitility.Awaitility.await()
                        .pollInSameThread()
                        .atMost(10, TimeUnit.SECONDS)
                        .until(() -> jdbc.sql("""
                            SELECT EXISTS (SELECT FROM pg_locks
                                WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                            """).query(Boolean.class).single());
                return pending;
            });
            java.util.Objects.requireNonNull(retry)
                    .get(15, TimeUnit.SECONDS)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("UNCHANGED"))
                    .andExpect(jsonPath("$.data.assigneeAccountId").value(first.id()))
                    .andExpect(jsonPath("$.data.assigneeLoginId").value("account_op_0001"))
                    .andExpect(jsonPath("$.data.assignSeq").value(1));
        }
        assertThat(events("EV-ACC-06")).isOne();
    }

    @Test
    @DisplayName("F-ACC-31 E3 같은 순번에 두 담당자 동시 배정은 하나만 성공한다")
    void concurrentAssignment() throws Exception {
        String check = handoff(withdrawal(false), false);
        var pair = race(() -> assign(check, first, 0), () -> assign(check, second, 0));
        int winner = pair.get(0).andReturn().getResponse().getStatus() == 200 ? 0 : 1;
        pair.get(winner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assignSeq").value(1));
        pair.get(1 - winner)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_ASSIGN_SEQ_MISMATCH"));
        read(root, "/" + check)
                .andExpect(jsonPath("$.data.assigneeAccountId").value(winner == 0 ? first.id() : second.id()));
        assertThat(events("EV-ACC-06")).isOne();
    }

    @Test
    @DisplayName("F-ACC-31 E4 API-ACC-68과 74 경합 시 열린 건 배정과 담당자 중지 중 하나만 성공한다")
    void concurrentStop() throws Exception {
        String check = handoff(driverStop(), true);
        var pair = race(() -> assign(check, first, 0), () -> stop(first));
        boolean assigned = pair.get(0).andReturn().getResponse().getStatus() == 200;
        if (assigned)
            pair.get(1)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_OPERATOR_ASSIGNMENT_REMAINS"))
                    .andExpect(jsonPath("$.details.remainingCount").value(1));
        else {
            pair.get(1).andExpect(status().isOk());
            pair.get(0)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_OPERATOR_NOT_ACTIVE"));
        }
        assertThat(jdbc.sql("""
            SELECT a.status || '/' || count(m.manual_check_id) FROM account a
            LEFT JOIN manual_check m ON a.account_id=m.assignee_id AND m.status='OPEN'
            WHERE a.account_id=? GROUP BY a.status
            """).param(first.id()).query(String.class).single())
                .isEqualTo(assigned ? "ACTIVE/1" : "STOPPED/0");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "경보 이름: BIL_WITHDRAWAL_CONFLICT",
                "경보 이름: ACC_WITHDRAWAL_UNRESOLVED",
                "경보 이름 ACC_DRIVER_STOP_UNRESOLVED 확인"
            })
    @DisplayName("F-ACC-31 A1·기본 API-ACC-73·74 경보 이름이 담긴 메모와 사유를 그대로 남긴다")
    void alertName(String value) throws Exception {
        var check = response(open(root, withdrawal(true).request(), value)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.result").value("CREATED")))
                .at("/data/manualCheckId")
                .asString();
        read(root, "/" + check).andExpect(jsonPath("$.data.note").value(value));
        assign(check, first, 0, value)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("ASSIGNED"));
        assertThat(jdbc.sql("""
            SELECT payload->>'reason' FROM outbox_event
            WHERE event_type='EV-ACC-06' AND payload->>'manualCheckId'=?
            """).param(check).query(String.class).list()).containsExactly(value, value);
    }

    @Test
    @DisplayName("API-ACC-73·74 상세와 EV-ACC-06에 노출될 연락처와 개인정보를 등록·배정 전에 거절한다")
    void privateReason() throws Exception {
        var origin = withdrawal(true);
        var check = created(withdrawal(true));
        for (var value : List.of(
                "경보 연락처 02-0000-0000",
                "담당 연락처 010.0000.0000",
                "연락처 +82 10 0000 0000",
                "생년월일 2000-01-01",
                "문의 test@example.invalid",
                "이름: 예시회원",
                "이름: BIL_WITHDRAWAL_CONFLICT",
                "경보 이름: 예시회원",
                "경보 이름: BIL_예시회원",
                "경보 이름: BIL_WITHDRAWAL_CONFLICT 이름: 예시회원",
                "경보 이름: ACC_WITHDRAWAL_UNRESOLVED 연락처 010-0000-0000",
                "경보 이름: BIL_WITHDRAWAL_CONFLICT 연락처 010-0000-0000 2회 시도",
                "경보 이름: BIL_WITHDRAWAL_CONFLICT, 이름 예시회원",
                "토큰: 임의입력값")) {
            open(root, origin.request(), value)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
            assign(check, first, 0, value)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        }
        read(root, "/" + check)
                .andExpect(jsonPath("$.data.note").value(NOTE))
                .andExpect(jsonPath("$.data.assigneeAccountId").value(nullValue()))
                .andExpect(jsonPath("$.data.assignSeq").value(0));
        assertThat(events("EV-ACC-06")).isOne();
        open(root, origin.request(), "경보 참조 01001234-0000-7000-8000-000000000000")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CREATED"));
    }
}
