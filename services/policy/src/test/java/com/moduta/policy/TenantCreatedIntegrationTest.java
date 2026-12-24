package com.moduta.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.infra.event.consume.TenantCreatedHandler;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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
                INSERT INTO tenant_snapshot (tenant_id, tenant_name, info_change_no, applied_no, latest_no)
                VALUES ('015','새가람시', 2, 2, 3)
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
