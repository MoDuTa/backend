package com.moduta.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.operating.ReconcileTenantClosures;
import com.moduta.policy.application.operating.ReconcileTenantClosures.Scope;
import com.moduta.policy.infra.client.TenantClient;
import com.moduta.policy.infra.client.TenantClient.Entry;
import com.moduta.policy.infra.event.consume.TenantCreatedHandler;
import com.moduta.policy.infra.event.consume.TenantInfoChangedHandler;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-11 신규 지자체 기본 정책 생성과 EV-POL-01 발행 대기 */
@IntegrationTest
@SpringBootTest
class TenantCreatedIntegrationTest {
    private static final OffsetDateTime REGISTERED = OffsetDateTime.parse("2026-01-14T23:59:59+09:00");
    private static final Instant NOW = REGISTERED.plusMinutes(2).toInstant();

    @Autowired
    TenantCreatedHandler handler;

    @Autowired
    TenantInfoChangedHandler info;

    @Autowired
    ReconcileTenantClosures daily;

    @MockitoBean
    TenantClient tenant;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    DatabaseTime time;

    @MockitoSpyBean
    Outbox outbox;

    @BeforeEach
    void setTime() {
        when(time.now()).thenReturn(NOW);
    }

    @Test
    @DisplayName("F-POL-11 첫 정책은 수신 처리 시각부터 매월 24시간 운영하고 상품·요금·환불·공지·감사를 만들지 않는다")
    void initial() {
        handler.handle(created("015"));
        String version = jdbc.sql("""
                SELECT d.version_id FROM document_version d
                JOIN operating_rule r USING (tenant_id,version_id)
                JOIN policy_change c USING (tenant_id,version_id,change_no)
                JOIN tenant_snapshot t USING (tenant_id)
                WHERE d.tenant_id = '015' AND d.change_kind = 'INITIAL' AND d.recorded_status = 'ACTIVE'
                  AND d.registered_by IS NULL AND d.reservation_id IS NULL AND d.effective_at = ?
                  AND c.action = 'REGISTER' AND c.actor_id IS NULL AND c.change_no = 1
                  AND t.tenant_name = '가람시' AND t.info_change_no = 1 AND t.applied_no = 1 AND t.latest_no = 1
                  AND r.monthly_operating_hours = '[]'::jsonb AND r.theft_hours = 4 AND r.loss_hours = 24
                  AND r.charge_unit_minutes IS NULL AND r.unit_fee IS NULL AND r.grace_minutes IS NULL
                  AND r.fee_cap IS NULL AND r.refund_days IS NULL AND r.refund_type IS NULL
                """)
                .param(REGISTERED.plusMinutes(2))
                .query(String.class)
                .single();
        assertThat(count("SELECT count(*) FROM pass_product")).isZero();
        assertThat(count("SELECT count(*) FROM audit_receipt")).isZero();
        assertThat(count("SELECT count(*) FROM notice_dispatch")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event")).isOne();
        var payload = json.readTree(jdbc.sql("""
                SELECT payload::text FROM outbox_event WHERE event_type='EV-POL-01'
                  AND tenant_id = '015' AND message_key = '015' AND schema_version = 1
                  AND topic = 'central.policy.local-policy-changed' AND occurred_at = ?
                """)
                .param(REGISTERED.plusMinutes(2))
                .query(String.class)
                .single());
        assertThat(payload.path("tenantId").asString()).isEqualTo("015");
        assertThat(payload.path("versionId").asString()).isEqualTo(version);
        assertThat(payload.path("changeAction").asString()).isEqualTo("REGISTER");
        assertThat(payload.path("changeNo").asLong()).isOne();
        assertThat(OffsetDateTime.parse(payload.path("effectiveAt").asString()).toInstant())
                .isEqualTo(NOW);
        assertThat(payload.path("monthlyOperatingHours")).isEqualTo(json.createArrayNode());
        assertThat(payload.path("products")).isEqualTo(json.createArrayNode());
        assertThat(payload.path("theftHours").asInt()).isEqualTo(4);
        assertThat(payload.path("lossHours").asInt()).isEqualTo(24);
        assertThat(payload.path("unitFee").isNull()).isTrue();
        assertThat(payload.path("refundType").isNull()).isTrue();
    }

    @Test
    @DisplayName("F-POL-11 E1 두 작업기가 다른 봉투로 동시에 받아도 정책과 발행은 한 번이고 최신 이름과 상태를 보존한다")
    void duplicate() {
        jdbc.sql("""
                INSERT INTO tenant_snapshot (tenant_id, tenant_name, info_change_no, applied_no, latest_no, is_import_open)
                VALUES ('015','새가람시', 2, 2, 3, true)
                """).update();
        var first = created("015");
        var second = created("015");
        var results = ConcurrentCalls.together(
                () -> {
                    handler.handle(first);
                    return true;
                },
                () -> {
                    handler.handle(second);
                    return true;
                });
        assertThat(results).allSatisfy(result -> assertThat(result.error()).isNull());
        handler.handle(first);
        assertThat(count("SELECT count(*) FROM processed_event")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM document_version")).isOne();
        assertThat(count("SELECT count(*) FROM policy_change")).isOne();
        assertThat(count("SELECT count(*) FROM outbox_event")).isOne();
        assertThat(count("""
                SELECT count(*) FROM tenant_snapshot WHERE tenant_id='015'
                  AND tenant_name='새가람시' AND info_change_no=2 AND applied_no=2 AND latest_no=3
                """)).isOne();
    }

    @Test
    @DisplayName("F-POL-11 E2 종료된 번호의 지연 통지는 무시하고 이름이 같은 새 번호에는 별도의 기본 정책을 만든다")
    void ended() {
        jdbc.sql("INSERT INTO tenant_snapshot(tenant_id,is_end_pending) VALUES ('017',true)")
                .update();
        handler.handle(created("017"));
        jdbc.sql("""
                INSERT INTO tenant_snapshot (tenant_id, tenant_name, info_change_no, applied_no, latest_no, ended_at)
                VALUES ('015', '가람시', 1, 5, 5, ?)
                """).param(REGISTERED.plusSeconds(45)).update();
        handler.handle(created("015"));
        handler.handle(created("016"));
        assertThat(jdbc.sql("SELECT tenant_id FROM document_version")
                        .query(String.class)
                        .list())
                .containsExactly("016");
        assertThat(jdbc.sql("SELECT tenant_id FROM outbox_event")
                        .query(String.class)
                        .list())
                .containsExactly("016");
    }

    @Test
    @DisplayName("F-POL-11 E3 발행 대기 저장 실패 시 처리 기록과 버전도 되돌리고 같은 이벤트로 복구한다")
    void retry() {
        var event = created("015");
        doThrow(new DataAccessResourceFailureException("아웃박스 저장 실패"))
                .doCallRealMethod()
                .when(outbox)
                .add(any());
        assertThatThrownBy(() -> handler.handle(event)).isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(count("SELECT count(*) FROM tenant_snapshot")).isZero();
        assertThat(count("SELECT count(*) FROM document_version")).isZero();
        assertThat(count("SELECT count(*) FROM policy_change")).isZero();
        assertThat(count("SELECT count(*) FROM processed_event")).isZero();
        handler.handle(event);
        assertThat(count("SELECT count(*) FROM outbox_event")).isOne();
        assertThat(count("SELECT count(*) FROM processed_event")).isOne();
    }

    @Test
    @DisplayName("F-POL-11 EV-TNT-01 봉투와 본문이 다르거나 등록 상태·판정값·순서·시각이 잘못되면 생성하지 않는다")
    void invalid() {
        assertMalformed(payload("015").put("tenantId", "016"));
        assertMalformed(payload("015").put("operationStatus", "ACTIVE"));
        assertMalformed(payload("015").put("appliedNo", 2));
        assertMalformed(payload("015").put("latestChangeNo", "1"));
        assertMalformed(payload("015").put("infoChangeNo", 1.1));
        assertMalformed(payload("015").put("appliedAt", ""));
        var contradictory = payload("015");
        ((ObjectNode) contradictory.path("flags")).put("isPolicySaveAllowed", true);
        assertMalformed(contradictory);
        assertThat(count("SELECT count(*) FROM processed_event")).isZero();
        assertThat(count("SELECT count(*) FROM tenant_snapshot")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-POL-16 E1 이름 변경·정정·중복·역순 통지는 정보 번호만 비교하고 동명 종료 지역을 구분한다")
    void infoChanged() {
        jdbc.sql("""
                INSERT INTO tenant_snapshot(tenant_id,tenant_name,info_change_no,applied_no,latest_no,ended_at,reconciled_at)
                VALUES ('001','가람시',2,4,4,now(),now())
                """).update();
        var first = changed("002", "가람시", 3);
        info.handle(first);
        info.handle(first);
        info.handle(changed("002", "다른시", 3));
        info.handle(changed("002", "옛이름", 2));
        var correction = changed("001", "정정시", 5);
        ((ObjectNode) correction.payload()).putArray("changedFields");
        info.handle(correction);
        assertThat(count("""
                SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND tenant_name='정정시'
                AND info_change_no=5 AND applied_no=4 AND latest_no=4 AND ended_at IS NOT NULL AND reconciled_at IS NOT NULL
                """)).isOne();
        assertThat(count("""
                SELECT count(*) FROM tenant_snapshot WHERE tenant_id='002' AND tenant_name='가람시'
                AND info_change_no=3 AND applied_no IS NULL AND latest_no IS NULL AND NOT is_import_open
                """)).isOne();
        assertThat(count("SELECT count(*) FROM processed_event")).isEqualTo(4);
        assertThat(count("SELECT count(*) FROM document_version")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-POL-16 봉투와 다른 지자체, 빈 이름, 잘못된 정보 변경 번호를 반영하지 않는다")
    void invalidInfo() {
        var wrong = changed("001", "가람시", 2);
        ((ObjectNode) wrong.payload()).put("tenantId", "002");
        var text = changed("001", "가람시", 2);
        ((ObjectNode) text.payload()).put("infoChangeNo", "2");
        for (var event : List.of(
                wrong,
                text,
                changed("000", "가람시", 2),
                changed("001", " ", 2),
                changed("001", "가람시", 0),
                changed("001", "가람시", 9007199254740992L))) {
            assertThatThrownBy(() -> info.handle(event)).isInstanceOf(UnreadableEventException.class);
        }
        assertThat(count("SELECT count(*) FROM processed_event")).isZero();
        assertThat(count("SELECT count(*) FROM tenant_snapshot")).isZero();
    }

    @Test
    @DisplayName("F-POL-16·11 이름과 생성 통지 누락을 기존 일일 대조에서 복구하고 번호마다 한 번만 원본을 읽는다")
    void dailyRecovery() {
        handler.handle(created("001"));
        directory(new Entry("001", "새가람시", 4), new Entry("002", "가람시", 1), new Entry("003", "준비시", 3));
        when(tenant.status("001")).thenReturn(status("001", "ACTIVE", 3));
        when(tenant.status("002")).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return status("002", "REGISTERED", 1);
        });
        when(tenant.status("003")).thenReturn(status("003", "READY", 2));
        daily.execute(Scope.DAILY);
        verify(tenant).directory();
        for (String id : List.of("001", "002", "003")) verify(tenant).status(id);
        assertThat(
                        count(
                                "SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND info_change_no=4 AND tenant_name='새가람시'"))
                .isOne();
        assertThat(
                        count(
                                "SELECT count(*) FROM tenant_snapshot WHERE tenant_id='003' AND applied_no=2 AND is_import_open"))
                .isOne();
        assertInitial("002");
        assertInitial("003");
        handler.handle(created("003"));
        daily.execute(Scope.DAILY);
        assertThat(count("SELECT count(*) FROM document_version")).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM outbox_event")).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM notice_dispatch")).isZero();
        assertThat(count("SELECT count(*) FROM pass_product")).isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "count",
                "duplicate",
                "number",
                "name",
                "missing",
                "failure",
                "fraction",
                "quoted",
                "numericName",
                "numericId",
                "floatCount",
                "numericTime"
            })
    @DisplayName("F-POL-16 E2 목록 전체를 검증하지 못하면 이름·최초 생성을 보류하고 기존 번호의 종료는 확인한다")
    void invalidDirectory(String problem) {
        info.handle(changed("001", "이전시", 2));
        info.handle(changed("002", "가람시", 1));
        var raw = json.createObjectNode().put("totalCount", 2).put("checkedAt", NOW.toString());
        var entries = raw.putArray("tenants");
        entries.addObject().put("tenantId", "001").put("tenantName", "변경시").put("infoChangeNo", 3);
        var item = entries.addObject()
                .put("tenantId", "003")
                .put("tenantName", "새지역")
                .put("infoChangeNo", 1);
        switch (problem) {
            case "fraction" -> item.put("infoChangeNo", 3.9);
            case "quoted" -> item.put("infoChangeNo", "3");
            case "numericName" -> item.put("tenantName", 123);
            case "numericId" -> item.put("tenantId", 123);
            case "floatCount" -> raw.put("totalCount", 2.1);
            case "numericTime" -> raw.put("checkedAt", 123);
            case "count" -> raw.put("totalCount", 3);
            case "duplicate" -> item.put("tenantId", "001");
            case "number" -> item.put("infoChangeNo", 0);
            case "name" -> item.put("tenantName", " ");
            case "missing" -> raw.remove("checkedAt");
            case "failure" -> when(tenant.directory()).thenThrow(RemoteCallException.noResponse("tenant", null));
            default -> throw new AssertionError(problem);
        }
        if (!problem.equals("failure")) {
            when(tenant.directory())
                    .thenAnswer(call -> ApiResponse.of(json.readValue(raw.toString(), TenantClient.Directory.class)));
        }
        when(tenant.status("001")).thenReturn(status("001", "READY", 2));
        when(tenant.status("002")).thenReturn(status("002", "ENDED", 4));
        daily.execute(Scope.DAILY);
        verify(tenant, never()).status("003");
        assertThat(
                        count(
                                "SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND info_change_no=2 AND tenant_name='이전시'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM tenant_snapshot WHERE tenant_id='002' AND reconciled_at IS NOT NULL"))
                .isOne();
        assertThat(count("SELECT count(*) FROM tenant_snapshot")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM document_version")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-POL-16 E2 API-TNT-29의 적용 번호가 소수이면 준비를 적용하거나 첫 정책을 만들지 않는다")
    void invalidAppliedNumber() {
        directory(new Entry("001", "가람시", 2));
        ObjectNode raw = json.valueToTree(status("001", "READY", 2).data());
        raw.put("appliedNo", 2.5);
        when(tenant.status("001"))
                .thenAnswer(call -> ApiResponse.of(json.readValue(raw.toString(), TenantClient.Status.class)));
        daily.execute(Scope.DAILY);
        assertThat(
                        count(
                                "SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND applied_no IS NULL AND NOT is_import_open"))
                .isOne();
        assertThat(count("SELECT count(*) FROM document_version")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-POL-16 E2 등록 대기·준비라도 판정 모순·조회 실패·종료 보류·목록 누락이면 복구하지 않는다")
    void unverified() {
        jdbc.sql("INSERT INTO tenant_snapshot(tenant_id,is_end_pending) VALUES ('003',true),('004',false)")
                .update();
        directory(
                new Entry("001", "가람시", 1),
                new Entry("002", "나래시", 1),
                new Entry("003", "다래시", 1),
                new Entry("005", "마루시", 1));
        var wrong = status("001", "READY", 2);
        ((ObjectNode) wrong.data().flags()).put("isRentalAllowed", true);
        when(tenant.status("001")).thenReturn(wrong);
        when(tenant.status("002")).thenThrow(RemoteCallException.noResponse("tenant", null));
        when(tenant.status("003")).thenReturn(status("003", "REGISTERED", 1));
        when(tenant.status("004")).thenReturn(status("004", "READY", 2));
        when(tenant.status("005")).thenReturn(status("005", "ENDED", 4));
        daily.execute(Scope.DAILY);
        verify(tenant).status("004");
        assertThat(count("SELECT count(*) FROM tenant_snapshot WHERE tenant_id='003' AND is_end_pending"))
                .isOne();
        assertThat(count("SELECT count(*) FROM tenant_snapshot WHERE tenant_id='005' AND ended_at IS NOT NULL"))
                .isOne();
        assertThat(count("SELECT count(*) FROM document_version")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "PAUSED"})
    @DisplayName("F-POL-11·16 E2 활성·운영 중지 중 누락은 일일 대조와 지연된 생성 통지 양쪽에서 보류한다")
    void operating(String state) {
        directory(new Entry("001", "새가람시", 3));
        when(tenant.status("001")).thenReturn(status("001", state, 5));
        daily.execute(Scope.DAILY);
        handler.handle(created("001"));
        assertThat(
                        count(
                                "SELECT count(*) FROM tenant_snapshot WHERE tenant_name='새가람시' AND applied_no=5 AND latest_no=5 AND NOT is_import_open"))
                .isOne();
        assertThat(count("SELECT count(*) FROM document_version")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-POL-16 1분 종료 대조가 준비를 확인해도 첫 정책은 일일 대조에서만 만든다")
    void dueOnly() {
        jdbc.sql("INSERT INTO tenant_snapshot(tenant_id,scheduled_end_at,latest_no) VALUES ('001',now(),3)")
                .update();
        when(tenant.status("001")).thenReturn(status("001", "READY", 4));
        daily.execute(Scope.DUE);
        verify(tenant, never()).directory();
        assertThat(count("SELECT count(*) FROM tenant_snapshot WHERE applied_no=4 AND is_import_open"))
                .isOne();
        assertThat(count("SELECT count(*) FROM document_version")).isZero();
        directory(new Entry("001", "가람시", 1));
        daily.execute(Scope.DAILY);
        assertInitial("001");
    }

    @Test
    @DisplayName("F-POL-11·16 대조 응답이 오기 전에 도착한 최신 적용과 종료 보류를 잠금 안에서 다시 확인한다")
    void staleStatus() {
        directory(new Entry("001", "가람시", 1), new Entry("002", "두번째시", 1));
        when(tenant.status("001")).thenAnswer(call -> {
            jdbc.sql("UPDATE tenant_snapshot SET applied_no=3,latest_no=3 WHERE tenant_id='001'")
                    .update();
            return status("001", "READY", 2);
        });
        when(tenant.status("002")).thenAnswer(call -> {
            jdbc.sql("UPDATE tenant_snapshot SET is_end_pending=true WHERE tenant_id='002'")
                    .update();
            return status("002", "REGISTERED", 1);
        });
        daily.execute(Scope.DAILY);
        assertThat(
                        count(
                                "SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND applied_no=3 AND NOT is_import_open"))
                .isOne();
        assertThat(count("SELECT count(*) FROM tenant_snapshot WHERE tenant_id='002' AND is_end_pending"))
                .isOne();
        assertThat(count("SELECT count(*) FROM document_version")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-POL-11·16 두 일일 대조는 더 최신인 이름과 종료 예정을 유지하고 누락된 준비 적용과 첫 정책을 한 번만 복구한다")
    void concurrentDaily() {
        jdbc.sql("""
                INSERT INTO tenant_snapshot(tenant_id,tenant_name,info_change_no,applied_no,latest_no,scheduled_end_at)
                VALUES ('001','새가람시',4,1,5,now()+interval '1 day')
                """).update();
        handler.handle(created("001"));
        assertThat(count("SELECT count(*) FROM document_version")).isZero();
        directory(new Entry("001", "옛가람시", 3));
        when(tenant.status("001")).thenReturn(status("001", "READY", 2));
        var results = ConcurrentCalls.twice(() -> {
            daily.execute(Scope.DAILY);
            return true;
        });
        assertThat(results).allSatisfy(call -> assertThat(call.error()).isNull());
        verify(tenant, times(2)).status("001");
        assertThat(count("""
                SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND tenant_name='새가람시' AND info_change_no=4
                AND latest_no=5 AND scheduled_end_at IS NOT NULL AND applied_no=2 AND is_import_open
                """)).isOne();
        assertInitial("001");
    }

    @Test
    @DisplayName("F-POL-11 E1 일일 대조와 지연 생성 통지가 경합해도 첫 버전과 발행 기록은 한 건이다")
    void concurrentRecovery() {
        directory(new Entry("001", "새가람시", 4));
        when(tenant.status("001")).thenReturn(status("001", "READY", 2));
        var calls = ConcurrentCalls.together(
                () -> {
                    daily.execute(Scope.DAILY);
                    return true;
                },
                () -> {
                    handler.handle(created("001"));
                    return true;
                });
        assertThat(calls).allSatisfy(call -> assertThat(call.error()).isNull());
        assertInitial("001");
        assertThat(
                        count(
                                "SELECT count(*) FROM tenant_snapshot WHERE tenant_name='새가람시' AND info_change_no=4 AND applied_no=2 AND is_import_open"))
                .isOne();
        assertThat(count("SELECT count(*) FROM processed_event")).isOne();
    }

    @Test
    @DisplayName("F-POL-11 E3 일일 대조에서 발행 기록 저장 실패 시 첫 버전과 원장을 되돌리고 다음 대조에서 복구한다")
    void retryRecovery() {
        directory(new Entry("001", "가람시", 1));
        when(tenant.status("001")).thenReturn(status("001", "READY", 2));
        doThrow(new DataAccessResourceFailureException("아웃박스 저장 실패"))
                .doCallRealMethod()
                .when(outbox)
                .add(any());
        daily.execute(Scope.DAILY);
        assertThat(count("SELECT count(*) FROM document_version")).isZero();
        assertThat(count("SELECT count(*) FROM policy_change")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
        daily.execute(Scope.DAILY);
        verify(tenant, times(2)).status("001");
        assertInitial("001");
    }

    private void assertInitial(String id) {
        assertThat(jdbc.sql("""
                SELECT count(*) FROM document_version d
                JOIN policy_change c USING(tenant_id,version_id,change_no)
                JOIN outbox_event o ON o.tenant_id=d.tenant_id AND o.payload->>'versionId'=d.version_id
                WHERE d.tenant_id=? AND d.change_kind='INITIAL' AND c.change_no=1 AND c.action='REGISTER'
                  AND o.event_type='EV-POL-01' AND o.payload->>'changeNo'='1' AND o.payload->>'products'='[]'
                """).param(id).query(Integer.class).single()).isOne();
        for (String table : List.of("document_version", "policy_change", "outbox_event")) {
            assertThat(jdbc.sql("SELECT count(*) FROM " + table + " WHERE tenant_id=?")
                            .param(id)
                            .query(Integer.class)
                            .single())
                    .isOne();
        }
    }

    private EventEnvelope changed(String id, String name, long number) {
        var p = json.createObjectNode()
                .put("tenantId", id)
                .put("tenantName", name)
                .put("infoChangeNo", number);
        p.putArray("changedFields").add("NAME");
        return new EventEnvelope(UUID.randomUUID(), "EV-TNT-03", 1, REGISTERED, id, p);
    }

    private void directory(Entry... entries) {
        var raw = json.writeValueAsString(new TenantClient.Directory(entries.length, List.of(entries), NOW));
        when(tenant.directory()).thenReturn(ApiResponse.of(json.readValue(raw, TenantClient.Directory.class)));
    }

    private ApiResponse<TenantClient.Status> status(String id, String state, long no) {
        boolean active = state.equals("ACTIVE");
        boolean operating = active || state.equals("PAUSED");
        boolean managed = operating || state.equals("READY");
        var flags = json.createObjectNode()
                .put("isSelectable", active)
                .put("isMapVisible", operating)
                .put("isPurchaseAllowed", active)
                .put("isRentalAllowed", active)
                .put("isPolicySaveAllowed", managed)
                .put("isAccountManageAllowed", managed)
                .put("isAssetRegistrationAllowed", managed);
        var raw = json.writeValueAsString(
                new TenantClient.Status(id, state, flags, null, NOW, no, no, NOW, state.equals("ENDED") ? NOW : null));
        return ApiResponse.of(json.readValue(raw, TenantClient.Status.class));
    }

    private void assertMalformed(ObjectNode payload) {
        var event = new EventEnvelope(UUID.randomUUID(), "EV-TNT-01", 1, REGISTERED, "015", payload);
        assertThatThrownBy(() -> handler.handle(event)).isInstanceOf(UnreadableEventException.class);
    }

    private EventEnvelope created(String tenantId) {
        return new EventEnvelope(UUID.randomUUID(), "EV-TNT-01", 1, REGISTERED, tenantId, payload(tenantId));
    }

    private ObjectNode payload(String tenantId) {
        var payload = json.createObjectNode();
        payload.put("tenantId", tenantId);
        payload.put("tenantName", "가람시");
        payload.put("infoChangeNo", 1);
        payload.put("operationStatus", "REGISTERED");
        payload.put("appliedNo", 1);
        payload.put("latestChangeNo", 1);
        payload.put("appliedAt", REGISTERED.toString());
        payload.putObject("flags")
                .put("isSelectable", false)
                .put("isMapVisible", false)
                .put("isPurchaseAllowed", false)
                .put("isRentalAllowed", false)
                .put("isPolicySaveAllowed", false)
                .put("isAccountManageAllowed", false)
                .put("isAssetRegistrationAllowed", false);
        return payload;
    }

    private int count(String query) {
        return jdbc.sql(query).query(Integer.class).single();
    }
}
