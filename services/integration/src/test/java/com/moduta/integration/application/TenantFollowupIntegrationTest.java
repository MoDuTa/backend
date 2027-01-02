package com.moduta.integration.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.integration.infra.TenantClient;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
class TenantFollowupIntegrationTest {
    @Autowired
    RunTenantFollowups runner;

    @Autowired
    TenantRecoveryQueue queue;

    @Autowired
    AssetPermission permission;

    @Autowired
    JdbcClient db;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JsonMapper json;

    @MockitoBean
    TenantClient tenant;

    private JsonNode state(String status, long no) {
        var data = json.createObjectNode()
                .put("tenantId", "001")
                .put("operationStatus", status)
                .put("appliedNo", no)
                .put("latestChangeNo", no)
                .put("appliedAt", "2026-12-28T00:00:00Z")
                .put("checkedAt", "2026-12-28T00:01:00Z");
        data.putObject("flags").put("isAssetRegistrationAllowed", !"ENDED".equals(status));
        return data;
    }

    private int count(String table) {
        return db.sql("select count(*) from " + table).query(Integer.class).single();
    }

    private void ready() {
        var data = state("READY", 2);
        permission.apply(data);
        when(tenant.status("001")).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return json.createObjectNode().set("data", data);
        });
    }

    private void isolateCheck() {
        ready();
        tx.executeWithoutResult(s -> queue.transfer());
        db.sql("update recovery_task set next_attempt_at=now()+interval '1 day' where step_code<>'CHECK_ASSETS'")
                .update();
    }

    @Test
    @DisplayName("F-ITG-15 최초 무응답과 추가 10회 후에만 ROOT 경보를 요청하고 같은 장애의 기한을 연장하지 않는다")
    void exhausted() {
        isolateCheck();
        doReturn(null).when(tenant).status("001");
        runner.execute();
        for (int failure = 1; failure <= 11; failure++) {
            int delay = switch (failure) {
                case 1 -> 1;
                case 2 -> 5;
                case 3 -> 30;
                default -> 300;
            };
            assertThat(db.sql("""
                    select extract(epoch from (next_attempt_at - max(h.occurred_at)))
                    from recovery_task t join recovery_history h using(task_id)
                    where t.timeout_count=? and t.status='WAITING' group by next_attempt_at
                    """).param(failure).query(Double.class).single()).isCloseTo(delay, within(0.9));
            if (failure < 11) {
                assertThat(count("alert_request")).isZero();
                assertThat(count("outbox_event")).isZero();
                db.sql("update recovery_task set next_attempt_at=now() where step_code='CHECK_ASSETS'")
                        .update();
                runner.retryDue();
            }
        }
        assertThat(count("recovery_task where reason_code='ITG_RETRY_EXHAUSTED' and attempts=11"))
                .isOne();
        assertThat(count("""
                alert_request a join outbox_event e on e.message_key=a.cause_id
                where a.kind='EXHAUSTED' and a.step_code='CHECK_ASSETS'
                and e.event_type='EV-COM-01' and e.topic='001.integration.ops-alert-requested'
                and e.payload->>'target'='ROOT' and e.payload->>'priority'='URGENT'
                and e.payload->>'alertType'='ITG_RETRY_EXHAUSTED'
                and e.payload->>'causeId'=a.cause_id and e.payload->>'businessId'=a.work_ref
                and e.payload->'params'->>'errorClass'='ITG_STATE_UNAVAILABLE'
                and (e.payload->>'validUntil')::timestamptz=a.requested_at+interval '24 hours'
                """)).isOne();
        var deadline = db.sql("select valid_until::text from alert_request")
                .query(String.class)
                .single();
        db.sql("update recovery_task set next_attempt_at=now(),timeout_count=10 where step_code='CHECK_ASSETS'")
                .update();
        runner.retryDue();
        assertThat(count("outbox_event")).isOne();
        assertThat(db.sql("select valid_until::text from alert_request")
                        .query(String.class)
                        .single())
                .isEqualTo(deadline);
        ready();
        db.sql("update recovery_task set next_attempt_at=now() where step_code='CHECK_ASSETS'")
                .update();
        runner.retryDue();
        assertThat(count("recovery_task where step_code='CHECK_ASSETS' and status='WAITING' and timeout_count=0"))
                .isOne();
    }

    @Test
    @DisplayName("F-ITG-15 한도 도달 기록이 롤백되면 경보와 발송 예약도 남지 않는다")
    void alertRollback() {
        isolateCheck();
        db.sql("update recovery_task set timeout_count=10, attempts=10 where step_code='CHECK_ASSETS'")
                .update();
        var claim = queue.claim().orElseThrow();
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
                    queue.finish(claim, TenantRecoveryQueue.Outcome.NO_RESPONSE);
                    assertThat(count("outbox_event")).isOne();
                    throw new IllegalStateException("rollback");
                }))
                .hasMessage("rollback");
        assertThat(count("alert_request")).isZero();
        assertThat(count("outbox_event")).isZero();
        assertThat(count("recovery_task where timeout_count=10")).isOne();
    }

    @Test
    @DisplayName("F-ITG-05·15 대상 없음과 미확정은 재시도 이력 없이 대기하고 대상 확정 후 다시 판정한다")
    void scopeCanChange() {
        ready();
        db.sql(
                        "update tenant_state set migration_scope='NONE', scope_org_ids='[]', scope_ref='scope', scope_confirmed_at=now()")
                .update();
        runner.execute();
        assertThat(count("recovery_task where status='WAITING' and attempts=0 and step_code<>'CHECK_ASSETS'"))
                .isEqualTo(2);
        db.sql(
                        "update tenant_state set migration_scope='UNKNOWN', scope_org_ids=null, scope_ref=null, scope_confirmed_at=null")
                .update();
        db.sql("update recovery_task set next_attempt_at=now() where status='WAITING'")
                .update();
        runner.execute();
        assertThat(count("recovery_history")).isZero();
        assertThat(count("recovery_task where status='WAITING' and claim_no=2")).isEqualTo(3);
        db.sql(
                        "update tenant_state set migration_scope='REQUIRED', scope_org_ids='[\"001\"]', scope_ref='scope', scope_confirmed_at=now()")
                .update();
        db.sql("update recovery_task set next_attempt_at=now() where status='WAITING'")
                .update();
        runner.execute();
        assertThat(count("recovery_history where result_code='UNSUPPORTED'")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ITG-05·15 두 실행기가 동시에 기동해도 종료 작업별로 한 번만 처리하고 미구현 파기는 완료하지 않는다")
    void concurrent() throws Exception {
        permission.apply(state("ENDED", 7));
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Void> run = () -> {
                gate.await(10, TimeUnit.SECONDS);
                runner.execute();
                return null;
            };
            var first = pool.submit(run);
            var second = pool.submit(run);
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }
        runner.execute();
        assertThat(count("recovery_task where target_kind='TENANT' and target_ref='7'"))
                .isEqualTo(3);
        assertThat(count("recovery_history")).isEqualTo(3);
        assertThat(count("tenant_followup where completed_at is not null")).isEqualTo(2);
        assertThat(count("recovery_task where step_code='PURGE_MEMBER_BODIES' and status='PAUSED'"))
                .isOne();
        assertThat(count("tenant_followup where task='PURGE_MEMBER_BODIES' and completed_at is null"))
                .isOne();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ITG-15 실행 직전 원본에서 종료를 발견하면 과거 준비 작업은 실행하지 않는다")
    void endBeforeStart() {
        ready();
        doReturn(json.createObjectNode().set("data", state("ENDED", 3)))
                .when(tenant)
                .status("001");
        runner.execute();
        runner.execute();
        assertThat(count("recovery_task where target_ref='2' and status='CLOSED'"))
                .isEqualTo(3);
        assertThat(count("recovery_history where result_code='SUPERSEDED'")).isEqualTo(3);
        assertThat(count("tenant_followup where applied_no=2 and completed_at is not null"))
                .isZero();
        assertThat(count("tenant_state where status='ENDED'")).isOne();
    }

    @Test
    @DisplayName("F-ITG-15 원본 장애 후 시각이 된 건만 재선점하고 조건 대기는 장애 횟수에서 제외한다")
    void retry() {
        ready();
        doThrow(new org.springframework.web.client.ResourceAccessException("Tenant unavailable"))
                .when(tenant)
                .status("001");
        runner.execute();
        db.sql("update recovery_task set next_attempt_at=now()+interval '1 hour'")
                .update();
        runner.retryDue();
        assertThat(count("recovery_task where status='WAITING' and attempts=1 and claim_no=1 and timeout_count=1"))
                .isEqualTo(3);
        doReturn(json.createObjectNode().set("data", state("READY", 2)))
                .when(tenant)
                .status("001");
        db.sql("update recovery_task set next_attempt_at=clock_timestamp()").update();
        runner.execute();
        assertThat(count("recovery_task where claim_no=2 and attempts=1")).isEqualTo(3);
        assertThat(count("recovery_task where status='WAITING'")).isEqualTo(3);
        assertThat(count("recovery_task where status='WAITING' and step_code='CHECK_ASSETS' and timeout_count=0"))
                .isOne();
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
    }

    @Test
    @DisplayName("F-ITG-15 선점 만료 후 재기동하면 이전 응답으로 결과나 예약을 덮지 않는다")
    void expired() {
        permission.apply(state("ENDED", 4));
        tx.executeWithoutResult(s -> queue.transfer());
        var old = queue.claim().orElseThrow();
        db.sql("update recovery_task set lease_until=clock_timestamp()-interval '1 second' where task_id=?")
                .param(old.id())
                .update();
        runner.execute();
        assertThat(queue.owns(old)).isFalse();
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> queue.finish(old, TenantRecoveryQueue.Outcome.DONE)))
                .isInstanceOf(TenantRecoveryQueue.ExpiredClaim.class);
        assertThat(count("recovery_task where claim_no=2")).isOne();
        assertThat(count("recovery_history")).isEqualTo(3);
        assertThat(count("tenant_followup where completed_at is not null")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ITG-15 완료 직후 예외가 나면 업무와 완료 기록을 함께 롤백한다")
    void rollback() {
        permission.apply(state("ENDED", 6));
        tx.executeWithoutResult(s -> queue.transfer());
        db.sql("update recovery_task set next_attempt_at=now()+interval '1 hour' where step_code<>'STOP_REGISTRATION'")
                .update();
        var claim = queue.claim().orElseThrow();
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
                    queue.finish(claim, TenantRecoveryQueue.Outcome.DONE);
                    throw new IllegalStateException("rollback");
                }))
                .hasMessage("rollback");
        assertThat(queue.owns(claim)).isTrue();
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
        assertThat(count("recovery_history")).isZero();
    }

    @Test
    @DisplayName("F-ITG-15 원본 조회 중 다른 실행기가 재선점하면 늦은 응답을 사본과 결과에 반영하지 않는다")
    void lateResponse() {
        ready();
        tx.executeWithoutResult(s -> queue.transfer());
        db.sql("update recovery_task set next_attempt_at=now()+interval '1 hour' where step_code<>'CHECK_ASSETS'")
                .update();
        doAnswer(call -> {
                    db.sql(
                                    "update recovery_task set lease_until=clock_timestamp()-interval '1 second' where status='RUNNING'")
                            .update();
                    var replacement = queue.claim().orElseThrow();
                    assertThat(replacement.generation()).isEqualTo(2);
                    return json.createObjectNode().set("data", state("ENDED", 3));
                })
                .when(tenant)
                .status("001");
        runner.execute();
        assertThat(count("tenant_state where status='READY' and applied_no=2")).isOne();
        assertThat(count("recovery_task where claim_no=2 and status='RUNNING'")).isOne();
        assertThat(count("recovery_history")).isZero();
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"STOP_REGISTRATION", "CHECK_SENT_ASSETS"})
    @DisplayName("F-ITG-15 두 실행자가 미구현 이력 하나만 재예약하고 실패하면 다음 주기에 복구한다")
    void requeue(String step) throws Exception {
        permission.apply(state("ENDED", 6));
        tx.executeWithoutResult(s -> queue.transfer());
        db.sql("update recovery_task set next_attempt_at=now()+interval '1 hour' where step_code<>?")
                .param(step)
                .update();
        var old = queue.claim().orElseThrow();
        tx.executeWithoutResult(s -> queue.finish(old, TenantRecoveryQueue.Outcome.UNSUPPORTED));
        tx.executeWithoutResult(t -> {
            db.sql(
                            "insert into recovery_history(history_id,task_id,action_ref,occurred_at,result_code) select 'late',task_id,'late',clock_timestamp()+interval '1 second','RETRY' from recovery_task where step_code=?")
                    .param(step)
                    .update();
            assertThat(queue.requeueImplemented()).isZero();
            t.setRollbackOnly();
        });
        tx.executeWithoutResult(t -> {
            db.sql("update tenant_followup set completed_at=now() where task=?")
                    .param(step)
                    .update();
            assertThat(queue.requeueImplemented()).isZero();
            t.setRollbackOnly();
        });
        tx.executeWithoutResult(t -> {
            db.sql("update tenant_state set applied_no=7,change_no=7 where singleton_id=1")
                    .update();
            assertThat(queue.requeueImplemented()).isZero();
            t.setRollbackOnly();
        });
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
                    assertThat(queue.requeueImplemented()).isOne();
                    throw new IllegalStateException();
                }))
                .isInstanceOf(IllegalStateException.class);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> work = () -> tx.execute(s -> queue.requeueImplemented());
            var a = pool.submit(work);
            var b = pool.submit(work);
            assertThat(a.get() + b.get()).isOne();
        }
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
        assertThat(queue.owns(old)).isFalse();
        runner.execute();
        runner.execute();
        assertThat(count("recovery_history")).isEqualTo(2);
        assertThat(count("tenant_followup where completed_at is not null")).isOne();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"READY,CHECK_ASSETS", "ACTIVE,FILL_MISSING"})
    @DisplayName("F-ITG-05·15 자산 미구현 보류만 두 실행기 중 하나가 재개하고 설정 누락은 완료하지 않는다")
    void assetRequeue(String status, String step) throws Exception {
        var source = state(status, 8);
        permission.apply(source);
        doReturn(json.createObjectNode().set("data", source)).when(tenant).status("001");
        tx.executeWithoutResult(s -> queue.transfer());
        db.sql("update recovery_task set next_attempt_at=now()+interval '1 hour' where step_code<>?")
                .param(step)
                .update();
        var claim = queue.claim().orElseThrow();
        tx.executeWithoutResult(s -> queue.finish(claim, TenantRecoveryQueue.Outcome.UNSUPPORTED));
        tx.executeWithoutResult(s -> {
            db.sql("update tenant_state set applied_no=9,change_no=9").update();
            assertThat(queue.requeueImplemented()).isZero();
            s.setRollbackOnly();
        });
        tx.executeWithoutResult(s -> {
            db.sql("update recovery_history set result_code='RETRY'").update();
            assertThat(queue.requeueImplemented()).isZero();
            s.setRollbackOnly();
        });
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> action = () -> tx.execute(s -> queue.requeueImplemented());
            var a = pool.submit(action);
            var b = pool.submit(action);
            assertThat(a.get() + b.get()).isOne();
        }
        runner.execute();
        runner.execute();
        assertThat(count("recovery_task where status='WAITING' and claim_no=2")).isOne();
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
    }
}
