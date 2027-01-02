package com.moduta.notification.application.push;

import static com.moduta.notification.application.port.PushProvider.Outcome.*;
import static org.assertj.core.api.Assertions.*;

import com.moduta.common.core.error.*;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.notification.application.notice.RemoveNotice;
import com.moduta.notification.application.port.PushProvider;
import com.moduta.notification.application.port.PushProvider.*;
import com.moduta.notification.domain.PushTokenProtection;
import com.moduta.notification.infra.push.MockFcm;
import com.moduta.notification.infra.scheduler.PushScheduler;
import java.io.IOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.*;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.*;

/** F-NTF-03 알림 저장 및 전송. 최초 저장 결과부터 실제 PostgreSQL의 선점·삭제·결과 반영을 검증한다. */
@IntegrationTest
@SpringBootTest
class DispatchPushIntegrationTest {
    @Autowired
    CommonErrorCodes errors;

    @ParameterizedTest
    @ValueSource(strings = {"missing", "length", "same"})
    @DisplayName("F-NTF-03 · 키 누락·길이 오류·동일 키 설정은 선점 전 차단해 대기 건을 보존한다")
    void badConfiguration(String kind) {
        seed(false, false);
        var env = new MockEnvironment();
        var key = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
        if (!kind.equals("missing")) {
            env.setProperty("moduta.notification.push.cipher-key", key);
            env.setProperty("moduta.notification.push.search-key", kind.equals("length") ? "AA==" : key);
        }
        var dispatch = new DispatchPush(
                store,
                tx,
                () -> {
                    throw new AssertionError();
                },
                new PushTokenProtection(env, errors),
                time);
        assertThatThrownBy(dispatch::execute).isInstanceOf(BusinessException.class);
        assertThat(value("SELECT status FROM delivery")).isEqualTo("PENDING");
        assertThat(value("SELECT count(*) FROM delivery_attempt")).isEqualTo("0");
        run(ACCEPTED);
        verify("ACCEPTED", "ACCEPTED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("API-NTF-14·F-NTF-03 E5 · 선점 잠금을 기다린 삭제가 호출 전에 끝나면 전송하지 않는다")
    void removedAfterCommit(boolean retry) throws Exception {
        seed(true, retry);
        var claimed = new CountDownLatch(1);
        var deleted = new CountDownLatch(1);
        var pause = new TransactionTemplate(tx.getTransactionManager()) {
            private boolean first = true;

            @Override
            public <T> T execute(TransactionCallback<T> action) {
                if (!first) return super.execute(action);
                first = false;
                T result = super.execute(status -> {
                    T attempt = action.doInTransaction(status);
                    claimed.countDown();
                    awaitBlocked("삭제가 공지 잠금을 기다리지 않음");
                    return attempt;
                });
                await(deleted);
                return result;
            }
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var dispatch = worker(pause, (token, id, deadline) -> new Result(ACCEPTED));
            var sending = pool.submit(dispatch::execute);
            await(claimed);
            try {
                remove.execute("notice", "master");
            } finally {
                deleted.countDown();
            }
            sending.get(10, TimeUnit.SECONDS);
        }
        assertThat(calls).hasValue(0);
        assertThat(value("SELECT status FROM notice")).isEqualTo("REMOVED");
        verify("SKIPPED", retry ? new String[] {"TEMP_FAILED", "SKIPPED"} : new String[] {"SKIPPED"});
        assertThat(value("SELECT reason FROM delivery_attempt WHERE result='SKIPPED'"))
                .isEqualTo("NOTICE_REMOVED");
    }

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PushStore store;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    PushTokenProtection protection;

    @Autowired
    DatabaseTime time;

    @Autowired
    RemoveNotice remove;

    @Autowired
    ApplicationContext context;

    private boolean corrupt;
    private final AtomicInteger calls = new AtomicInteger();

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        for (String name : List.of("cipher-key", "search-key")) {
            String key = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
            registry.add("moduta.notification.push." + name, () -> key);
        }
    }

    private void sql(String query) {
        jdbc.sql(query).update();
    }

    private String value(String query) {
        return jdbc.sql(query).query(String.class).single();
    }

    private void registration(String device, int revision) {
        var token = protection.protect(device, "fake-" + device);
        jdbc.sql("""
            INSERT INTO app_preference(account_id,device_id,choice,os_permission,revision)
            VALUES('owner',?,'ON','GRANTED',?)
            ON CONFLICT(account_id,device_id) DO UPDATE SET revision=excluded.revision,
                choice=excluded.choice,os_permission=excluded.os_permission
            """).params(device, revision).update();
        jdbc.sql("""
            INSERT INTO push_registration(device_id,account_id,session_id,absolute_expires_at,token_key,token_cipher,revision)
            VALUES(?,'owner','session',now()+interval '1 hour',?,?,?)
            """)
                .params(device, token.getKey(), corrupt ? new byte[32] : token.getCipher(), revision)
                .update();
    }

    private void seed(boolean important, boolean retry) {
        registration("기기", 1);
        if (important) sql("""
            INSERT INTO notice(notice_id,notice_type,title,body,audience,status,posted_at,posted_by)
            VALUES('notice','IMPORTANT','제목','본문',jsonb_build_object('sendValidUntil',now()+interval '1 hour'),
              'POSTED',now(),'master')
            """);
        jdbc.sql("""
            INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,
               occurred_at,requested_at,priority,payload,notice_id,expires_at)
            VALUES ('r',?,?,'event','001','APP','owner',now(),now(),?,'{}',?,now()+interval '30 minutes')
            """)
                .params(
                        important ? "NOTIFICATION" : "RENTAL",
                        important ? "NTF_IMPORTANT_NOTICE" : "RETURN_DONE",
                        important ? "BULK" : "URGENT",
                        important ? "notice" : null)
                .update();
        sql("""
            INSERT INTO inbox_item(notification_id,tenant_id,request_id,title,body,received_at)
            VALUES ('n','001','r','제목','본문',now())
            """);
        delivery();
        if (retry) {
            sql("UPDATE delivery SET status='TEMP_FAILED'");
            sql("""
                INSERT INTO delivery_attempt(delivery_id,tenant_id,attempt_no,attempted_at,finished_at,result)
                SELECT delivery_id,tenant_id,1,now(),now(),'TEMP_FAILED' FROM delivery
                """);
        }
    }

    private void field(String kind, String action) {
        registration("기기", 1);
        jdbc.sql("""
            INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,
                business_ref,occurred_at,requested_at,priority,payload,expires_at)
            VALUES('r','FIELD_OPS',?,'task:2','001','APP','owner','task',now(),now(),'NORMAL',
                jsonb_build_object('taskId','task','changeType',?::text,'assignSeq',2),now()+interval '10 minutes')
            """).params(kind, action).update();
        sql("""
            INSERT INTO inbox_item(notification_id,tenant_id,request_id,title,body,received_at)
            VALUES('n','001','r','기사','작업',now())
            """);
        jdbc.sql("""
            INSERT INTO field_assignment(tenant_id,task_id,driver_id,assignment_no,action,assigned_at)
            VALUES('001','task','owner',2,?,now()),('002','task','owner',7,'RELEASE',now()),
              ('001','task','another',8,'ASSIGN',now()),('001','other','owner',9,'RELEASE',now())
            """).param(action).update();
        delivery();
    }

    @ParameterizedTest
    @CsvSource({
        "FOP_MANUAL_REASSIGNED,ASSIGN",
        "FOP_MANUAL_REASSIGNED,RELEASE",
        "FOP_DESTINATION_CHANGED,DESTINATION",
        "FOP_URGENT_RECOVERY_ASSIGNED,ASSIGN"
    })
    @DisplayName("F-NTF-03 EV-FOP-03 · 다른 지역·작업·기사의 최신 순서는 유효한 배정·해제·목적지 푸시를 지우지 않는다")
    void currentField(String kind, String action) {
        field(kind, action);
        run(ACCEPTED);
        assertThat(calls).hasValue(1);
        verify("ACCEPTED", "ACCEPTED");
    }

    private void reassign() {
        sql("""
            UPDATE field_assignment SET assignment_no=3,action='RELEASE'
            WHERE tenant_id='001' AND task_id='task' AND driver_id='owner'
            """);
    }

    @ParameterizedTest
    @ValueSource(strings = {"stale", "action", "missing", "quantity", "payload", "retry"})
    @DisplayName("F-NTF-03 EV-FOP-03 · 최초 및 재시도 전 배정 순서·동작·작업이 다르거나 사본이 없으면 생략한다")
    void staleField(String scenario) {
        boolean retry = scenario.equals("retry");
        if (scenario.equals("quantity")) field("FOP_QUANTITY_CHANGED", "QUANTITY");
        else field("FOP_MANUAL_REASSIGNED", "ASSIGN");
        if (retry) {
            run(UNAVAILABLE);
            sql("UPDATE delivery SET next_attempt_at=now()");
        }
        switch (scenario) {
            case "action" -> sql("UPDATE field_assignment SET action='RELEASE' WHERE assignment_no=2");
            case "missing" -> sql("DELETE FROM field_assignment WHERE assignment_no=2");
            case "payload" -> sql("UPDATE send_request SET payload=payload-'taskId'");
            case "quantity" -> {}
            default -> reassign();
        }
        run(ACCEPTED);
        assertThat(calls).hasValue(retry ? 1 : 0);
        verify("SKIPPED", retry ? new String[] {"TEMP_FAILED", "SKIPPED"} : new String[] {"SKIPPED"});
        assertThat(value("SELECT reason FROM delivery_attempt WHERE result='SKIPPED'"))
                .isEqualTo("ASSIGNMENT_CHANGED");
    }

    @Test
    @DisplayName("F-NTF-03 EV-FOP-03 · UNKNOWN 전송 중 해제가 적용되면 늦은 일시 실패를 재예약하지 않는다")
    void fieldChangedDuringSend() {
        field("FOP_MANUAL_REASSIGNED", "ASSIGN");
        worker(tx, (token, id, deadline) -> {
                    assertThat(value("SELECT status FROM delivery")).isEqualTo("UNKNOWN");
                    reassign();
                    return new Result(UNAVAILABLE);
                })
                .execute();
        run(ACCEPTED);
        assertThat(calls).hasValue(1);
        verify("SKIPPED", "SKIPPED");
        assertThat(value("SELECT reason FROM delivery_attempt")).isEqualTo("ASSIGNMENT_CHANGED");
    }

    private void awaitBlocked(String failure) {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!jdbc.sql(
                        "SELECT EXISTS(SELECT FROM pg_stat_activity WHERE pg_backend_pid()=ANY(pg_blocking_pids(pid)))")
                .query(Boolean.class)
                .single()) {
            if (System.nanoTime() > limit) throw new AssertionError(failure);
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ASSIGN", "RELEASE"})
    @DisplayName("F-NTF-03 EV-FOP-03 · 배정 갱신과 결과 기록 경합 시 같은 기사 재배정 전의 배정·해제를 재시도하지 않는다")
    void reassignedBeforeRetry(String action) throws Exception {
        field("FOP_MANUAL_REASSIGNED", action);
        var started = new CountDownLatch(1);
        var updated = new CountDownLatch(1);
        var dispatch = worker(tx, (token, id, deadline) -> {
            started.countDown();
            await(updated);
            return new Result(UNAVAILABLE);
        });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var sending = pool.submit(dispatch::execute);
            await(started);
            tx.executeWithoutResult(status -> {
                sql("""
                    UPDATE field_assignment SET assignment_no=4,action='ASSIGN'
                    WHERE tenant_id='001' AND task_id='task' AND driver_id='owner'
                    """);
                updated.countDown();
                awaitBlocked("결과 기록이 배정 갱신을 기다리지 않음");
                assertThat(value("SELECT status FROM delivery FOR UPDATE NOWAIT"))
                        .isEqualTo("UNKNOWN");
            });
            sending.get(10, TimeUnit.SECONDS);
        }
        verify("SKIPPED", "SKIPPED");
        assertThat(calls).hasValue(1);
        assertThat(value("SELECT reason FROM delivery_attempt")).isEqualTo("ASSIGNMENT_CHANGED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-NTF-03 · 대량 3천 건 뒤의 긴급·보통을 신규와 재시도 모두 우선하고 동순위는 시각·전달 번호로 정렬한다")
    void priorityBeforeBatchLimit(boolean retry) {
        registration("기기", 1);
        sql("""
            INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,
                occurred_at,requested_at,priority,payload,expires_at)
            SELECT 'bulk-'||i,'RENTAL','TENANT_STOPPED','bulk-'||i,'001','APP','owner',
                now(),now(),'BULK','{}',now()+interval '1 hour' FROM generate_series(1,3000) i
            """);
        sql("""
            INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,
                occurred_at,requested_at,priority,payload,expires_at)
            SELECT id,'RENTAL',kind,id,'001','APP','owner',now(),now(),priority,'{}',now()+interval '5 minutes'
            FROM (VALUES ('normal','OVERDUE_STARTED','NORMAL'),('urgent-c','RETURN_DENIED','URGENT'),
                         ('urgent-b','RETURN_DENIED','URGENT'),('urgent-a','RETURN_DENIED','URGENT'),
                         ('future','RETURN_DENIED','URGENT')) AS requests(id,kind,priority)
            """);
        sql("""
            INSERT INTO inbox_item(notification_id,tenant_id,request_id,title,body,received_at)
            SELECT request_id,tenant_id,request_id,'제목','본문',now() FROM send_request
            """);
        jdbc.sql("""
            INSERT INTO delivery(delivery_id,request_id,tenant_id,channel,destination_key,recipient_id,session_id,
                registration_revision,token_key,expires_at,status,next_attempt_at)
            SELECT r.request_id,r.request_id,r.tenant_id,'PUSH',encode(sha256(convert_to(g.device_id,'UTF8')),'hex'),
                g.account_id,g.session_id,g.revision,g.token_key,r.expires_at,?,
                now()+CASE WHEN r.priority='BULK' THEN interval '-3 minutes'
                           WHEN r.priority='NORMAL' THEN interval '-2 minutes'
                           WHEN r.request_id='urgent-c' THEN interval '-1 minute'
                           WHEN r.request_id='future' THEN interval '3 minutes' ELSE interval '0' END
            FROM send_request r JOIN push_registration g ON g.account_id=r.target_id
            """).param(retry ? "TEMP_FAILED" : "PENDING").update();
        if (retry) sql("""
            INSERT INTO delivery_attempt(delivery_id,tenant_id,attempt_no,attempted_at,finished_at,result)
            SELECT delivery_id,tenant_id,1,next_attempt_at-interval '4 minutes',next_attempt_at-interval '4 minutes',
                'TEMP_FAILED' FROM delivery
            """);
        var sent = new ArrayList<String>();
        new DispatchPush(
                        store,
                        tx,
                        () -> (token, id, deadline) -> {
                            sent.add(id);
                            return new Result(ACCEPTED);
                        },
                        protection,
                        time)
                .execute();
        assertThat(sent)
                .hasSize(32)
                .startsWith("urgent-c", "urgent-a", "urgent-b", "normal")
                .doesNotContain("future");
        assertThat(sent.subList(4, 32)).allMatch(id -> id.startsWith("bulk-"));
    }

    private void delivery() {
        sql("""
            INSERT INTO delivery(delivery_id,request_id,tenant_id,channel,destination_key,recipient_id,session_id,
              registration_revision,token_key,expires_at,status,next_attempt_at)
            SELECT 'd-'||g.device_id,r.request_id,r.tenant_id,'PUSH',encode(sha256(convert_to(g.device_id,'UTF8')),'hex'),
              g.account_id,g.session_id,g.revision,g.token_key,r.expires_at,'PENDING',now()
            FROM push_registration g JOIN send_request r ON r.target_id=g.account_id
            ON CONFLICT DO NOTHING
            """);
    }

    private DispatchPush worker(TransactionTemplate transaction, Sender sender) {
        return new DispatchPush(
                store,
                transaction,
                () -> (token, id, deadline) -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    assertThat(id).isEqualTo("n");
                    assertThat(token).startsWith("fake-");
                    calls.incrementAndGet();
                    return sender.send(token, id, deadline);
                },
                protection,
                time);
    }

    private void run(Outcome outcome) {
        worker(tx, (token, id, deadline) -> new Result(outcome)).execute();
    }

    private void verify(String state, String... history) {
        assertThat(value("SELECT status FROM delivery")).isEqualTo(state);
        assertThat(jdbc.sql("SELECT result FROM delivery_attempt ORDER BY attempt_no")
                        .query(String.class)
                        .list())
                .containsExactly(history);
        assertThat(value("SELECT count(*) FROM inbox_item")).isEqualTo("1");
        assertThat(value("SELECT count(*) FROM delivery WHERE next_attempt_at IS NOT NULL"))
                .isEqualTo("0");
    }

    private static final String UNAUTHENTICATED = """
            {"error":{"code":401,"status":"UNAUTHENTICATED","message":"private-response"}}
            """;

    private void twoDevices() {
        seed(false, false);
        registration("second", 1);
        delivery();
        sql("UPDATE delivery SET next_attempt_at=now()-interval '1 minute' WHERE delivery_id='d-기기'");
    }

    @Test
    @DisplayName("F-NTF-03 E3·E4 · 공통 인증 오류는 첫 건만 영구 실패로 남기고 교체 후 다음 기기만 발송한다")
    void authenticationFailure(@TempDir Path directory) throws IOException {
        twoDevices();
        try (var fcm = new MockFcm(directory, UNAUTHENTICATED)) {
            var dispatch = new DispatchPush(store, tx, fcm.provider(time), protection, time);
            dispatch.execute();
            assertThat(fcm.calls()).isEqualTo(1);
            assertThat(value("SELECT status FROM delivery WHERE delivery_id='d-기기' AND next_attempt_at IS NULL"))
                    .isEqualTo("PERM_FAILED");
            assertThat(value(
                            "SELECT status FROM delivery WHERE delivery_id='d-second' AND next_attempt_at IS NOT NULL"))
                    .isEqualTo("PENDING");
            assertThat(value("SELECT count(*) FROM delivery_attempt")).isEqualTo("1");
            assertThat(value("SELECT reason FROM delivery_attempt WHERE result='PERM_FAILED'"))
                    .isEqualTo("PROVIDER_AUTH_FAILED");
            assertThat(value("SELECT count(*) FROM push_registration")).isEqualTo("2");
            fcm.rotate();
            dispatch.execute();
            dispatch.execute();
            assertThat(fcm.calls()).isEqualTo(2);
            assertThat(value("SELECT status FROM delivery WHERE delivery_id='d-second'"))
                    .isEqualTo("ACCEPTED");
            assertThat(value("SELECT count(*) FROM delivery_attempt WHERE delivery_id='d-기기'"))
                    .isEqualTo("1");
        }
    }

    @ParameterizedTest
    @CsvSource({"expired,EXPIRED", "account,WITHDRAWN", "session,SESSION_ENDED", "registration,REGISTRATION_REPLACED"})
    @DisplayName("F-NTF-03 E5·E6 · 인증 복구 뒤 대기하던 재시도도 원래 기한·차단·등록 변경을 확인한다")
    void resumeAfterAuthenticationFailure(String change, String reason, @TempDir Path directory) throws IOException {
        twoDevices();
        sql("UPDATE delivery SET status='TEMP_FAILED' WHERE delivery_id='d-second'");
        sql("""
                INSERT INTO delivery_attempt(delivery_id,tenant_id,attempt_no,attempted_at,finished_at,result)
                VALUES('d-second','001',1,now(),now(),'TEMP_FAILED')
                """);
        var schedule = value("SELECT next_attempt_at FROM delivery WHERE delivery_id='d-second'");
        try (var fcm = new MockFcm(directory, UNAUTHENTICATED)) {
            var dispatch = new DispatchPush(store, tx, fcm.provider(time), protection, time);
            dispatch.execute();
            assertThat(
                            value(
                                    "SELECT next_attempt_at FROM delivery WHERE delivery_id='d-second' AND status='TEMP_FAILED'"))
                    .isEqualTo(schedule);
            assertThat(value("SELECT count(*) FROM delivery_attempt WHERE delivery_id='d-second'"))
                    .isEqualTo("1");
            if (change.equals("registration")) sql("UPDATE app_preference SET revision=2 WHERE device_id='second'");
            sql(
                    switch (change) {
                        case "expired" -> "UPDATE send_request SET expires_at=now()";
                        case "account" -> "INSERT INTO account_block(account_id,withdrawn_at) VALUES('owner',now())";
                        case "session" ->
                            "INSERT INTO session_block(account_id,session_id,ended_at) VALUES('owner','session',now())";
                        case "registration" -> "UPDATE push_registration SET revision=2 WHERE device_id='second'";
                        default -> throw new AssertionError();
                    });
            fcm.rotate();
            dispatch.execute();
            assertThat(fcm.calls()).isEqualTo(1);
            assertThat(
                            value(
                                    "SELECT reason FROM delivery_attempt WHERE delivery_id='d-second' AND attempt_no=2 AND result='SKIPPED'"))
                    .isEqualTo(reason);
        }
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-NTF-03 E3 · 401 헤더 뒤 본문이 끊겨도 결과 불명으로 남기고 다음 기기를 선점하지 않는다")
    void truncatedAuthenticationFailure(@TempDir Path directory, CapturedOutput output) throws IOException {
        twoDevices();
        try (var fcm = new MockFcm(directory, "{\"error\":", 100)) {
            var dispatch = new DispatchPush(store, tx, fcm.provider(time), protection, time);
            dispatch.execute();
            assertThat(fcm.calls()).isEqualTo(1);
            assertThat(value("SELECT result FROM delivery_attempt")).isEqualTo("UNKNOWN");
            assertThat(output.getAll()).doesNotContain("PROVIDER_AUTH_FAILED");
            assertThat(value("SELECT status FROM delivery WHERE delivery_id='d-second'"))
                    .isEqualTo("PENDING");
            fcm.rotate();
            dispatch.execute();
            assertThat(fcm.calls()).isEqualTo(2);
            assertThat(value("SELECT status FROM delivery WHERE delivery_id='d-second'"))
                    .isEqualTo("ACCEPTED");
        }
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-NTF-03 E3·E4 · 플랫폼 인증 실패는 등록을 해제하거나 다음 기기를 막지 않는다")
    void thirdPartyFailure(@TempDir Path directory, CapturedOutput output) throws IOException {
        twoDevices();
        try (var fcm = new MockFcm(directory, """
                {"error":{"code":401,"status":"UNAUTHENTICATED","details":[
                  {"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"THIRD_PARTY_AUTH_ERROR"}]}}
                """)) {
            var dispatch = new DispatchPush(store, tx, fcm.provider(time), protection, time);
            dispatch.execute();
            assertThat(fcm.calls()).isEqualTo(2);
            assertThat(output.getAll()).doesNotContain("PROVIDER_AUTH_FAILED");
            dispatch.execute();
            assertThat(fcm.calls()).isEqualTo(2);
            assertThat(
                            value(
                                    "SELECT count(*) FROM delivery_attempt WHERE result='PERM_FAILED' AND reason='THIRD_PARTY_AUTH_ERROR'"))
                    .isEqualTo("2");
            assertThat(value("SELECT count(*) FROM push_registration")).isEqualTo("2");
        }
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-NTF-03 E3 · 교체가 늦으면 다음 회차도 한 건에서 멈추고 읽을 수 없는 파일로는 선점하지 않는다")
    void delayedRotation(@TempDir Path directory, CapturedOutput output) throws IOException {
        twoDevices();
        registration("third", 1);
        delivery();
        try (var fcm = new MockFcm(directory, UNAUTHENTICATED)) {
            var dispatch = new DispatchPush(store, tx, fcm.provider(time), protection, time);
            dispatch.execute();
            dispatch.execute();
            assertThat(fcm.calls()).isEqualTo(2);
            assertThat(output.getAll())
                    .containsOnlyOnce("PROVIDER_AUTH_FAILED")
                    .doesNotContain("mock-old", "private-response", "fake-기기", "fake-second", "fake-third");
            assertThat(output.getAll().lines().filter(line -> line.contains("PROVIDER_AUTH_FAILED")))
                    .singleElement()
                    .asString()
                    .contains("WARN")
                    .endsWith("PROVIDER_AUTH_FAILED");
            assertThat(value("SELECT count(*) FROM delivery WHERE status='PENDING'"))
                    .isEqualTo("1");
            fcm.removeCredential();
            assertThatThrownBy(dispatch::execute)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("FCM credential unavailable");
            assertThat(value("SELECT count(*) FROM delivery_attempt")).isEqualTo("2");
            fcm.rotate();
            dispatch.execute();
            assertThat(fcm.calls()).isEqualTo(3);
            assertThat(value("SELECT count(*) FROM delivery WHERE status='ACCEPTED'"))
                    .isEqualTo("1");
        }
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-NTF-03 E3 · 접수 확인 뒤 공통 인증 실패가 재발하면 다시 경고한다")
    void warnAfterRecovery(CapturedOutput output) {
        twoDevices();
        registration("third", 1);
        delivery();
        var dispatch = worker(
                tx,
                (token, id, deadline) -> calls.get() == 2
                        ? new Result(ACCEPTED)
                        : new Result(REJECTED, Duration.ZERO, AuthFailure.COMMON));
        dispatch.execute();
        assertThat(output.getAll()).containsOnlyOnce("PROVIDER_AUTH_FAILED");
        dispatch.execute();
        assertThat(calls).hasValue(3);
        assertThat(output.getAll().lines().filter(line -> line.contains("PROVIDER_AUTH_FAILED")))
                .hasSize(2);
    }

    @Test
    @DisplayName("F-NTF-03 E3 · 두 Pod가 같은 후보를 읽으면 각 실행이 첫 공통 인증 실패에서 멈춘다")
    void concurrentAuthenticationFailures(@TempDir Path directory) throws Exception {
        twoDevices();
        registration("third", 1);
        delivery();
        try (var fcm = new MockFcm(directory, UNAUTHENTICATED);
                var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var ready = new CountDownLatch(2);
            var provider = fcm.provider(time);
            PushProvider concurrent = () -> {
                ready.countDown();
                await(ready);
                return provider.prepare();
            };
            var other = pool.submit(new DispatchPush(store, tx, concurrent, protection, time)::execute);
            new DispatchPush(store, tx, concurrent, protection, time).execute();
            other.get(15, TimeUnit.SECONDS);
            assertThat(fcm.calls()).isEqualTo(2);
            assertThat(
                            value(
                                    "SELECT count(DISTINCT delivery_id) FROM delivery_attempt WHERE reason='PROVIDER_AUTH_FAILED'"))
                    .isEqualTo("2");
            assertThat(value("SELECT count(*) FROM delivery WHERE status='PENDING'"))
                    .isEqualTo("1");
            fcm.rotate();
            new DispatchPush(store, tx, provider, protection, time).execute();
            assertThat(fcm.calls()).isEqualTo(3);
            assertThat(value("SELECT count(*) FROM delivery WHERE status='ACCEPTED'"))
                    .isEqualTo("1");
        }
    }

    @Test
    @DisplayName("F-NTF-03 기본 · 운영 발송은 기본으로 비활성이고 기기마다 최초 전달만 한 번 접수한다")
    void devices() {
        assertThat(context.getBeansOfType(PushScheduler.class)).isEmpty();
        assertThat(context.getBeansOfType(PushProvider.class)).isEmpty();
        seed(false, false);
        registration("second", 1);
        delivery();
        var targets = new ArrayList<String>();
        var push = worker(tx, (token, id, deadline) -> {
            targets.add(token);
            return new Result(ACCEPTED);
        });
        push.execute();
        push.execute();
        assertThat(targets).containsExactlyInAnyOrder("fake-기기", "fake-second");
        assertThat(value("SELECT count(*) FROM delivery_attempt WHERE result='ACCEPTED' AND tenant_id='001'"))
                .isEqualTo("2");
        assertThat(value("SELECT count(*) FROM read_receipt")).isEqualTo("0");
    }

    @ParameterizedTest
    @CsvSource({
        "account,WITHDRAWN",
        "session,SESSION_ENDED",
        "missing,SESSION_INFO_MISSING",
        "revision,REGISTRATION_REPLACED",
        "key,REGISTRATION_REPLACED",
        "different,REGISTRATION_REPLACED",
        "device,NOT_REGISTERED",
        "off,CHOICE_OFF",
        "denied,OS_PERMISSION_DENIED",
        "expired,EXPIRED",
        "notice,EXPIRED",
        "corrupt,TOKEN_UNREADABLE",
        "scope,SCOPE_MISMATCH",
        "request,EXPIRED",
        "no-inbox,INBOX_MISSING"
    })
    @DisplayName("F-NTF-03 E2·E5·E6 · 최초 조건과 현재 등록·차단·기한을 대조하고 생략은 되돌리지 않는다")
    void skip(String change, String reason) {
        corrupt = change.equals("corrupt");
        seed(change.equals("notice"), true);
        sql(
                switch (change) {
                    case "account" -> "INSERT INTO account_block(account_id,withdrawn_at) VALUES('owner',now())";
                    case "session" ->
                        "INSERT INTO session_block(account_id,session_id,ended_at) VALUES('owner','session',now())";
                    case "missing" -> "UPDATE delivery SET session_id=NULL";
                    case "revision" -> "UPDATE delivery SET registration_revision=0";
                    case "key" -> "UPDATE delivery SET token_key='old'";
                    case "different" -> "UPDATE delivery SET session_id='old'";
                    case "device" -> "UPDATE delivery SET destination_key='unregistered'";
                    case "off" -> "UPDATE app_preference SET choice='OFF',revision=2";
                    case "denied" -> "UPDATE app_preference SET os_permission='DENIED',revision=2";
                    case "notice" -> "UPDATE notice SET audience=jsonb_build_object('sendValidUntil',now())";
                    case "expired" -> "UPDATE delivery SET expires_at=now()";
                    case "request" -> "UPDATE send_request SET expires_at=now()";
                    case "scope" -> "UPDATE delivery SET recipient_id='other'";
                    case "no-inbox" -> "DELETE FROM inbox_item";
                    case "corrupt" -> "UPDATE delivery SET next_attempt_at=now()";
                    default -> throw new AssertionError();
                });
        run(ACCEPTED);
        if (change.equals("off")) registration("기기", 3);
        run(ACCEPTED);
        assertThat(calls).hasValue(0);
        assertThat(value("SELECT reason FROM delivery_attempt WHERE attempt_no=2 AND result='SKIPPED'"))
                .isEqualTo(reason);
        assertThat(value("SELECT status FROM delivery")).isEqualTo("SKIPPED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-NTF-03 E4 · 영구 무효는 같은 등록만 지우며 같은 토큰의 새 버전과 수신 선택은 유지한다")
    void invalid(boolean replace) {
        seed(false, false);
        worker(tx, (token, id, deadline) -> {
                    if (replace) {
                        sql("DELETE FROM push_registration");
                        registration("기기", 2);
                    }
                    return new Result(TOKEN_INVALID);
                })
                .execute();
        verify("PERM_FAILED", "PERM_FAILED");
        assertThat(value("SELECT reason FROM delivery_attempt")).isEqualTo("TOKEN_INVALID");
        assertThat(value("SELECT choice FROM app_preference")).isEqualTo("ON");
        assertThat(value("SELECT count(*) FROM push_registration")).isEqualTo(replace ? "1" : "0");
    }

    @Test
    @DisplayName("F-NTF-03 E3 · 재시도 시각과 횟수를 지키며 미전달을 확인한 경우만 재개한다")
    void retry() {
        seed(false, false);
        worker(tx, (token, id, deadline) -> new Result(QUOTA_EXCEEDED, Duration.ofMinutes(5)))
                .execute();
        assertThat(value("SELECT next_attempt_at>=updated_at+interval '299 seconds' FROM delivery"))
                .isEqualTo("t");
        run(ACCEPTED);
        assertThat(calls).hasValue(1);
        sql("UPDATE delivery SET next_attempt_at=now()");
        run(UNAVAILABLE);
        assertThat(value("SELECT next_attempt_at>=updated_at+interval '119 seconds' FROM delivery"))
                .isEqualTo("t");
        sql("UPDATE delivery SET next_attempt_at=now()");
        run(UNAVAILABLE);
        run(ACCEPTED);
        assertThat(calls).hasValue(3);
        verify("TEMP_FAILED", "TEMP_FAILED", "TEMP_FAILED", "TEMP_FAILED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"request", "delivery", "notice", "session"})
    @DisplayName("F-NTF-03 E3·E5·E6 · 최초와 재시도에 업무·개별 전달·공지·세션 중 가장 이른 종료 시각을 넘긴다")
    void earliestDeadline(String source) {
        seed(true, false);
        var until = time.now().plusSeconds(300).atOffset(ZoneOffset.UTC);
        switch (source) {
            case "request" ->
                jdbc.sql("UPDATE send_request SET expires_at=?").param(until).update();
            case "delivery" ->
                jdbc.sql("UPDATE delivery SET expires_at=?").param(until).update();
            case "notice" ->
                jdbc.sql("UPDATE notice SET audience=jsonb_build_object('sendValidUntil',?::timestamptz)")
                        .param(until)
                        .update();
            case "session" -> {
                sql("UPDATE app_preference SET revision=2");
                jdbc.sql("UPDATE push_registration SET revision=2,absolute_expires_at=?")
                        .param(until)
                        .update();
                sql("UPDATE delivery SET registration_revision=2");
            }
            default -> throw new AssertionError();
        }
        var dispatch = worker(tx, (token, id, deadline) -> {
            assertThat(deadline).isEqualTo(until.toInstant());
            return new Result(calls.get() == 1 ? UNAVAILABLE : ACCEPTED);
        });
        dispatch.execute();
        assertThat(value("SELECT next_attempt_at IS NOT NULL FROM delivery")).isEqualTo("t");
        sql("UPDATE delivery SET next_attempt_at=now()");
        dispatch.execute();
        verify("ACCEPTED", "TEMP_FAILED", "ACCEPTED");
        assertThat(calls).hasValue(2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-NTF-03 E5 · 선점 뒤 호출 직전에 만료되면 전달만 생략하고 재예약하지 않는다")
    void expiredBeforePost(boolean retry) {
        seed(false, retry);
        run(EXPIRED);
        run(ACCEPTED);
        verify("SKIPPED", retry ? new String[] {"TEMP_FAILED", "SKIPPED"} : new String[] {"SKIPPED"});
        assertThat(value("SELECT reason FROM delivery_attempt ORDER BY attempt_no DESC LIMIT 1"))
                .isEqualTo("EXPIRED");
        assertThat(calls).hasValue(1);
        assertThat(value("SELECT count(*) FROM push_registration")).isEqualTo("1");
    }

    @Test
    @DisplayName("F-NTF-03 E6 · 재시도 선점 뒤 세션이 만료되면 세션 만료 사유로 생략한다")
    void sessionExpiresBeforePost() {
        seed(false, true);
        sql("UPDATE app_preference SET revision=2");
        sql("UPDATE push_registration SET revision=2,absolute_expires_at=now()+interval '2 seconds'");
        sql("UPDATE delivery SET registration_revision=2");
        worker(tx, (token, id, deadline) -> {
                    jdbc.sql("SELECT pg_sleep_until(absolute_expires_at) FROM push_registration")
                            .query()
                            .singleRow();
                    assertThat(time.now()).isAfterOrEqualTo(deadline);
                    return new Result(EXPIRED);
                })
                .execute();
        verify("SKIPPED", "TEMP_FAILED", "SKIPPED");
        assertThat(calls).hasValue(1);
        assertThat(value("SELECT reason FROM delivery_attempt WHERE attempt_no=2"))
                .isEqualTo("SESSION_EXPIRED");
    }

    @Test
    @DisplayName("F-NTF-03 E3·E5 · 기한에 닿는 재시도는 예약하지 않는다")
    void retryTooLate() {
        seed(true, false);
        sql("UPDATE delivery SET expires_at=now()+interval '50 seconds'");
        run(QUOTA_EXCEEDED);
        verify("TEMP_FAILED", "TEMP_FAILED");
    }

    @ParameterizedTest
    @CsvSource({"UNKNOWN,UNKNOWN,PROVIDER_UNKNOWN", "REJECTED,PERM_FAILED,PROVIDER_REJECTED"})
    @DisplayName("F-NTF-03 E3 · 결과 불명과 일반 영구 거부는 다시 보내거나 등록을 해제하지 않는다")
    void terminal(Outcome result, String status, String reason) {
        seed(false, false);
        run(result);
        run(ACCEPTED);
        verify(status, status);
        assertThat(value("SELECT reason FROM delivery_attempt")).isEqualTo(reason);
        assertThat(calls).hasValue(1);
        assertThat(value("SELECT count(*) FROM push_registration")).isEqualTo("1");
    }

    @Test
    @DisplayName("F-NTF-03 E6 · 최초 등록의 세션 만료에 도달하면 새 발송을 시작하지 않는다")
    void sessionExpiry() {
        seed(false, false);
        sql("UPDATE app_preference SET revision=2");
        sql("UPDATE push_registration SET revision=2,absolute_expires_at=now()+interval '1 second'");
        sql("UPDATE delivery SET registration_revision=2");
        jdbc.sql("SELECT pg_sleep(1)").query().singleRow();
        run(ACCEPTED);
        verify("SKIPPED", "SKIPPED");
        assertThat(value("SELECT reason FROM delivery_attempt")).isEqualTo("SESSION_EXPIRED");
        assertThat(calls).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    @DisplayName("F-NTF-03 E3 · 결과 기록 롤백 후 저장만 복구하고 반복 실패해도 추가 발송하지 않는다")
    void recovery(int failures) {
        seed(false, false);
        var writes = new AtomicInteger();
        var failing = new TransactionTemplate(tx.getTransactionManager()) {
            @Override
            public void executeWithoutResult(Consumer<TransactionStatus> action) {
                super.executeWithoutResult(status -> {
                    action.accept(status);
                    if (writes.incrementAndGet() <= failures) throw new DataAccessResourceFailureException("simulated");
                });
            }
        };
        var dispatch = worker(failing, (token, id, deadline) -> new Result(ACCEPTED));
        if (failures == 1) dispatch.execute();
        else assertThatThrownBy(dispatch::execute).isInstanceOf(DataAccessResourceFailureException.class);
        run(ACCEPTED);
        assertThat(writes).hasValue(2);
        assertThat(calls).hasValue(1);
        String expected = failures == 1 ? "ACCEPTED" : "UNKNOWN";
        verify(expected, expected);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    @Test
    @DisplayName("F-NTF-03 기본 · 두 Pod가 같은 후보를 읽어도 한 번만 호출한다")
    void race() throws Exception {
        seed(false, false);
        var ready = new CountDownLatch(2);
        PushProvider provider = () -> {
            ready.countDown();
            await(ready);
            return (token, id, deadline) -> {
                calls.incrementAndGet();
                return new Result(ACCEPTED);
            };
        };
        var dispatch = new DispatchPush(store, tx, provider, protection, time);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var other = pool.submit(dispatch::execute);
            dispatch.execute();
            other.get(10, TimeUnit.SECONDS);
        }
        assertThat(calls).hasValue(1);
        verify("ACCEPTED", "ACCEPTED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-NTF-05 A2·F-NTF-03 E5 · 전달이 이미 잠겨 선점하지 못해도 공지 공유 잠금을 먼저 잡는다")
    void noticeFirst(boolean retry) throws Exception {
        seed(true, retry);
        var candidate = store.due().getFirst();
        var locked = new CountDownLatch(1);
        var done = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var holder = pool.submit(() -> tx.executeWithoutResult(status -> {
                value("SELECT delivery_id FROM delivery FOR UPDATE");
                locked.countDown();
                await(done);
            }));
            await(locked);
            var claim = pool.submit(() -> tx.executeWithoutResult(status -> {
                assertThat(store.claim(candidate)).isNull();
                // DB의 별도 연결에서 공지 배타 잠금이 거절되어야 한다.
                try (var observer = Executors.newVirtualThreadPerTaskExecutor()) {
                    var result = observer.submit(() -> assertThatThrownBy(
                                    () -> value("SELECT notice_id FROM notice FOR UPDATE NOWAIT"))
                            .rootCause()
                            .isInstanceOfSatisfying(
                                    java.sql.SQLException.class,
                                    ex -> assertThat(ex.getSQLState()).isEqualTo("55P03")));
                    result.get(5, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new AssertionError(failure);
                }
            }));
            try {
                claim.get(10, TimeUnit.SECONDS);
            } finally {
                done.countDown();
            }
            holder.get(10, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("API-NTF-14·F-NTF-03 E5 · 삭제가 먼저 잠그면 기존 후보도 선점하지 못한다")
    void deleteFirst(boolean retry) throws Exception {
        seed(true, retry);
        var locked = new CountDownLatch(1);
        var done = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var delete = pool.submit(() -> tx.executeWithoutResult(status -> {
                value("SELECT notice_id FROM notice FOR UPDATE");
                locked.countDown();
                await(done);
                remove.execute("notice", "master");
            }));
            await(locked);
            try {
                pool.submit(() -> run(ACCEPTED)).get(5, TimeUnit.SECONDS);
            } finally {
                done.countDown();
            }
            delete.get(10, TimeUnit.SECONDS);
        }
        run(ACCEPTED);
        assertThat(value("SELECT status FROM notice")).isEqualTo("REMOVED");
        assertThat(calls).hasValue(0);
        verify("SKIPPED", retry ? new String[] {"TEMP_FAILED", "SKIPPED"} : new String[] {"SKIPPED"});
        assertThat(value("SELECT reason FROM delivery_attempt WHERE result='SKIPPED'"))
                .isEqualTo("NOTICE_REMOVED");
    }

    @ParameterizedTest
    @CsvSource({
        "false,ACCEPTED,ACCEPTED",
        "true,ACCEPTED,ACCEPTED",
        "false,UNAVAILABLE,SKIPPED",
        "true,UNAVAILABLE,SKIPPED"
    })
    @DisplayName("API-NTF-14·F-NTF-03 E5 · 선점 후 전송 중 삭제해도 늦은 접수는 보존하고 재예약은 막는다")
    void dispatchFirst(boolean retry, Outcome late, String result) throws Exception {
        seed(true, retry);
        sql("INSERT INTO read_receipt(notification_id,account_id,tenant_id,read_at) VALUES('n','owner','001',now())");
        var started = new CountDownLatch(1);
        var deleted = new CountDownLatch(1);
        var dispatch = worker(tx, (token, id, deadline) -> {
            started.countDown();
            await(deleted);
            return new Result(late);
        });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var sending = pool.submit(dispatch::execute);
            await(started);
            try {
                assertThat(value("SELECT status FROM delivery")).isEqualTo("UNKNOWN");
                remove.execute("notice", "master");
            } finally {
                deleted.countDown();
            }
            sending.get(10, TimeUnit.SECONDS);
        }
        run(ACCEPTED);
        assertThat(value("SELECT status FROM notice")).isEqualTo("REMOVED");
        assertThat(value("SELECT count(*) FROM read_receipt")).isEqualTo("1");
        assertThat(calls).hasValue(1);
        verify(result, retry ? new String[] {"TEMP_FAILED", result} : new String[] {result});
    }
}
