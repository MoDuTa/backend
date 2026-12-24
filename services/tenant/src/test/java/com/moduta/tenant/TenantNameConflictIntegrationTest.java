package com.moduta.tenant;

import static org.assertj.core.api.Assertions.*;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.tenant.infra.event.consume.TenantNameConflictHandler;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-15 지자체 기본 정보 목록 조회 E3. 실제 중복 기록과 함수, 아웃박스를 함께 검증한다. */
@SpringBootTest(properties = "moduta.tenant.name-alert-validity=6h")
@IntegrationTest
class TenantNameConflictIntegrationTest {
    private static final String TOPIC = "001.station.tenant-name-conflict";
    private static final Instant NOW = Instant.parse("2026-12-24T04:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class AlertTime {
        @Bean
        DatabaseTime databaseTime() {
            return () -> NOW;
        }
    }

    @Autowired
    TenantNameConflictHandler handler;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @BeforeEach
    void seed() {
        jdbc.sql("""
                INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,
                    operation_status,deployment_status,master_issuance_status,info_change_no)
                VALUES ('001','테스트시','0123456789',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED',9)
                """).update();
    }

    @Test
    @DisplayName("F-TNT-15 E3 정리 후 철거 전에도 정보 번호만 올리고 이전 번호 재전송을 무시한다")
    void correctOnce() {
        endAndCleanUp();
        var original = event(9);
        handler.handle(original, TOPIC, "001");
        handler.handle(original, TOPIC, "001");
        handler.handle(event(9), TOPIC, "001");

        assertThat(jdbc.sql("""
                SELECT count(*) FROM tenant WHERE tenant_id='001' AND info_change_no=10 AND tenant_name='테스트시'
                    AND official_code='0123456789' AND south_latitude=35 AND west_longitude=125 AND north_latitude=36
                    AND east_longitude=126 AND operation_status='ENDED' AND cleanup_completed_at IS NOT NULL
                    AND applied_status_change_no=3 AND latest_status_change_no=4 AND version=1
                """).query(Integer.class).single()).isOne();
        assertThat(jdbc.sql("SELECT operation_type FROM operation_history")
                        .query(String.class)
                        .list())
                .containsExactly("CORRECT");
        assertThat(jdbc.sql("""
                SELECT payload = '{"tenantId":"001","tenantName":"테스트시","infoChangeNo":10,"changedFields":[]}'::jsonb
                    AND event_type='EV-TNT-03' AND schema_version=1 AND topic='central.tenant.info-changed'
                    AND message_key='001' AND tenant_id='001' FROM outbox_event
                """).query(Boolean.class).single()).isTrue();
    }

    @Test
    @DisplayName("F-TNT-15 E3 같은 번호의 동시 통지 두 건은 최초 정정 한 번, 재발 시 ROOT 경보 한 번만 기록한다")
    void concurrentNotifications() throws Exception {
        concurrent(9);
        concurrent(10);
        handler.handle(event(9), TOPIC, "001");
        assertThat(infoNumber()).isEqualTo(10);
        assertThat(jdbc.sql("SELECT operation_type FROM operation_history ORDER BY history_id")
                        .query(String.class)
                        .list())
                .containsExactly("CORRECT", "NAME_ALERT");
        assertThat(jdbc.sql("SELECT event_type FROM outbox_event")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("EV-TNT-03", "EV-COM-01");
        var alert = json.readTree(jdbc.sql("""
                SELECT payload::text FROM outbox_event
                WHERE event_type='EV-COM-01' AND schema_version=1 AND topic='central.tenant.ops-alert-requested'
                  AND tenant_id='001' AND message_key='001:10' AND occurred_at='2026-12-24T04:00:00Z'
                """).query(String.class).single());
        assertThat(alert.path("alertType").asString()).isEqualTo("TNT_NAME_CONFLICT_REPEATED");
        assertThat(alert.path("target").asString()).isEqualTo("ROOT");
        assertThat(alert.path("priority").asString()).isEqualTo("URGENT");
        assertThat(alert.path("causeId").asString()).isEqualTo("001:10");
        assertThat(alert.path("businessId").asString()).isEqualTo("001");
        assertThat(alert.path("params").path("tenantId").asString()).isEqualTo("001");
        assertThat(alert.path("params").path("infoChangeNo").asLong()).isEqualTo(10);
        assertThat(alert.path("occurredAt").asString()).endsWith("+09:00");
        assertThat(alert.path("validUntil").asString()).endsWith("+09:00");
        assertThat(Instant.parse(alert.path("occurredAt").asString())).isEqualTo(NOW);
        assertThat(Instant.parse(alert.path("validUntil").asString())).isEqualTo(NOW.plusSeconds(21600));
    }

    @Test
    @DisplayName("F-TNT-15 E3 다른 발신 지역·키·봉투·본문의 통지를 버리고 올바른 재시도 토픽에서는 처리한다")
    void validateOrigin() {
        var original = event(9);
        handler.handle(original, "002.station.tenant-name-conflict", "001");
        handler.handle(original, TOPIC, "002");
        handler.handle(original, TOPIC, null);
        handler.handle(event("002", original.payload()), TOPIC, "001");
        handler.handle(event("001", json.readTree("""
                {"tenantId":"002","infoChangeNo":9}
                """)), TOPIC, "001");
        assertUntouched();
        assertThat(processed()).isZero();
        handler.handle(original, TOPIC + ".tenant-central.retry-1000", "001");
        assertThat(infoNumber()).isEqualTo(10);
    }

    @Test
    @DisplayName("F-TNT-15 E3 없는 지자체·현재와 다른 번호·철거 완료 통지는 정정하지 않는다")
    void rejectRetiredOrUnknown() {
        handler.handle(event("002", json.readTree("""
                {"tenantId":"002","infoChangeNo":9}
                """)), "002.station.tenant-name-conflict", "002");
        handler.handle(event(8), TOPIC, "001");
        handler.handle(event(10), TOPIC, "001");
        endAndCleanUp();
        jdbc.sql("""
                INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at,checked_at)
                VALUES ('removed','001','TEARDOWN','COMPLETED',now(),now())
                """).update();
        handler.handle(event(9), TOPIC, "001");
        assertUntouched();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-2", "9.1", "\"9\"", "null", "9007199254740992"})
    @DisplayName("F-TNT-15 E3 EV-STN-03의 정보 변경 번호가 유효한 정수가 아니면 실패 처리한다")
    void invalidNumber(String value) {
        var invalid = event("001", json.readTree("{\"tenantId\":\"001\",\"infoChangeNo\":" + value + "}"));
        assertThatThrownBy(() -> handler.handle(invalid, TOPIC, "001")).isInstanceOf(UnreadableEventException.class);
        assertUntouched();
        assertThat(processed()).isZero();
    }

    @Test
    @DisplayName("F-TNT-15 E3 원본 이름이 공백이면 정정 이력과 중복 기록까지 되돌려 같은 통지로 복구한다")
    void invalidName() {
        jdbc.sql("UPDATE tenant SET tenant_name=?").param("\t").update();
        var original = event(9);
        assertThatThrownBy(() -> handler.handle(original, TOPIC, "001")).isInstanceOf(IllegalStateException.class);
        assertUntouched();
        assertThat(processed()).isZero();
        jdbc.sql("UPDATE tenant SET tenant_name='테스트시'").update();
        handler.handle(original, TOPIC, "001");
        assertThat(infoNumber()).isEqualTo(10);
    }

    @Test
    @DisplayName("F-TNT-15 E3 원본 번호의 상한을 넘는 정정은 발행을 보류하고 처리 완료로 남기지 않는다")
    void exhaustedNumber() {
        jdbc.sql("UPDATE tenant SET info_change_no=9007199254740991").update();
        var original = event(9_007_199_254_740_991L);
        assertThatThrownBy(() -> handler.handle(original, TOPIC, "001"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(infoNumber()).isEqualTo(9_007_199_254_740_991L);
        assertThat(processed()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    private void concurrent(long number) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                handler.handle(event(number), TOPIC, "001");
                return null;
            });
            barrier.await(10, TimeUnit.SECONDS);
            handler.handle(event(number), TOPIC, "001");
            first.get(10, TimeUnit.SECONDS);
        }
    }

    private void endAndCleanUp() {
        jdbc.sql("""
                UPDATE tenant SET operation_status='ENDED', status_reason='종료', status_actor_role='CENTRAL_MASTER',
                    termination_type='NORMAL', ended_at=now(), cleanup_completed_at=now(),
                    applied_status_change_no=3, latest_status_change_no=4
                """).update();
    }

    private EventEnvelope event(long number) {
        return event("001", json.createObjectNode().put("tenantId", "001").put("infoChangeNo", number));
    }

    private EventEnvelope event(String id, JsonNode payload) {
        return new EventEnvelope(
                UUID.randomUUID(), "EV-STN-03", 1, NOW.atOffset(java.time.ZoneOffset.UTC), id, payload);
    }

    private long infoNumber() {
        return jdbc.sql("SELECT info_change_no FROM tenant WHERE tenant_id='001'")
                .query(Long.class)
                .single();
    }

    private int processed() {
        return jdbc.sql("SELECT count(*) FROM processed_event")
                .query(Integer.class)
                .single();
    }

    private void assertUntouched() {
        assertThat(infoNumber()).isEqualTo(9);
        assertThat(jdbc.sql("SELECT count(*) FROM operation_history")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isZero();
    }
}
