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

    @Test
    @DisplayName("F-ITG-05·15 대상 없음과 미확정은 재시도 이력 없이 대기하고 대상 확정 후 다시 판정한다")
    void scopeCanChange() {
        ready();
        db.sql(
                        "update tenant_state set migration_scope='NONE', scope_org_ids='[]', scope_ref='scope', scope_confirmed_at=now()")
                .update();
        runner.execute();
        assertThat(count("recovery_task where status='WAITING' and attempts=0")).isEqualTo(2);
        db.sql(
                        "update tenant_state set migration_scope='UNKNOWN', scope_org_ids=null, scope_ref=null, scope_confirmed_at=null")
                .update();
        db.sql("update recovery_task set next_attempt_at=now() where status='WAITING'")
                .update();
        runner.execute();
        assertThat(count("recovery_history")).isOne();
        assertThat(count("recovery_task where status='WAITING' and claim_no=2")).isEqualTo(2);
        db.sql(
                        "update tenant_state set migration_scope='REQUIRED', scope_org_ids='[\"001\"]', scope_ref='scope', scope_confirmed_at=now()")
                .update();
        db.sql("update recovery_task set next_attempt_at=now() where status='WAITING'")
                .update();
        runner.execute();
        assertThat(count("recovery_history where result_code='UNSUPPORTED'")).isEqualTo(3);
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
        doThrow(new IllegalStateException("Tenant unavailable")).when(tenant).status("001");
        runner.execute();
        runner.execute();
        assertThat(count("recovery_task where status='WAITING' and attempts=1 and claim_no=1"))
                .isEqualTo(3);
        doReturn(json.createObjectNode().set("data", state("READY", 2)))
                .when(tenant)
                .status("001");
        db.sql("update recovery_task set next_attempt_at=clock_timestamp()").update();
        runner.execute();
        assertThat(count("recovery_task where claim_no=2 and attempts=1")).isEqualTo(3);
        assertThat(count("recovery_task where status='WAITING'")).isEqualTo(2);
        assertThat(count("recovery_task where status='PAUSED' and step_code='CHECK_ASSETS'"))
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
}
