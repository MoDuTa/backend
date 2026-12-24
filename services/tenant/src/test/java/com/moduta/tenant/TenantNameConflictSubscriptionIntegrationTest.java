package com.moduta.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.tenant.application.tenant.ListTenantInfo;
import com.moduta.tenant.application.tenant.dto.TenantInfoResult;
import com.moduta.tenant.infra.event.consume.TenantNameConflictHandler;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-15 지자체 기본 정보 목록 조회 E3. 001을 철거하고 002만 배포 목록에 남겨 다시 기동한 상태다. */
@SpringBootTest
@IntegrationTest
@TestPropertySource(properties = "moduta.tenants=002")
class TenantNameConflictSubscriptionIntegrationTest {
    private static final String TOPIC = "002.station.tenant-name-conflict";

    @Autowired
    KafkaListenerEndpointRegistry listeners;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TenantNameConflictHandler handler;

    @Autowired
    ListTenantInfo listTenantInfo;

    @Autowired
    JsonMapper json;

    @Test
    @DisplayName("F-TNT-15 E3 철거한 001은 EV-STN-03 구독에서 빼고 002의 원본과 재시도 토픽을 등록한다")
    void subscribesOnlyToRemainingTenant() {
        var topics = listeners.getAllListenerContainers().stream()
                .map(container -> container.getContainerProperties().getTopics())
                .flatMap(Arrays::stream)
                .filter(topic -> topic.contains(".station.tenant-name-conflict"))
                .toList();

        assertThat(topics)
                .contains(TOPIC)
                .anyMatch(topic -> topic.startsWith(TOPIC + ".tenant-central.retry"))
                .allMatch(topic -> topic.startsWith("002."));
    }

    @Test
    @DisplayName("F-TNT-15 E3 002의 이름 충돌을 정정해도 중앙 목록에는 철거한 001의 원본이 남는다")
    void correctsRemainingTenantAndPreservesRemovedTenant() {
        jdbc.sql("""
                INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,
                    operation_status,deployment_status,master_issuance_status,info_change_no)
                VALUES ('001','서울','1000000001',37,126,38,127,'REGISTERED','WAITING','NOT_ISSUED',9),
                       ('002','대전','1000000002',36,127,37,128,'REGISTERED','WAITING','NOT_ISSUED',9)
                """).update();
        jdbc.sql("""
                INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at,checked_at)
                SELECT tenant_id,tenant_id,'DEPLOY','COMPLETED',now(),now() FROM tenant
                """).update();
        jdbc.sql("""
                UPDATE tenant SET current_deployment_job_id=tenant_id,deployment_status='COMPLETED',
                    master_issuance_status='ISSUED',operation_status='ACTIVE'
                """).update();
        jdbc.sql("""
                UPDATE tenant SET operation_status='ENDED',status_reason='종료',status_actor_role='CENTRAL_MASTER',
                    termination_type='NORMAL',ended_at=now(),cleanup_completed_at=now() WHERE tenant_id='001'
                """).update();
        jdbc.sql("""
                INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at,checked_at)
                VALUES ('removed','001','TEARDOWN','COMPLETED',now(),now())
                """).update();

        var payload = json.createObjectNode().put("tenantId", "002").put("infoChangeNo", 9);
        var event = new EventEnvelope(
                UUID.randomUUID(), "EV-STN-03", 1, OffsetDateTime.parse("2026-12-24T13:00:00+09:00"), "002", payload);
        handler.handle(event, TOPIC, "002");

        assertThat(listTenantInfo.execute(null).getTenants())
                .extracting(
                        TenantInfoResult::getTenantId,
                        TenantInfoResult::getTenantName,
                        TenantInfoResult::getInfoChangeNo)
                .containsExactlyInAnyOrder(tuple("001", "서울", 9L), tuple("002", "대전", 10L));
        assertThat(jdbc.sql("SELECT tenant_id FROM outbox_event WHERE event_type='EV-TNT-03'")
                        .query(String.class)
                        .list())
                .containsExactly("002");
    }
}
