package com.moduta.tenant;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.RedisTestConfiguration;
import com.moduta.tenant.application.tenant.RefreshTenantStatus;
import com.moduta.tenant.domain.TenantError;
import com.moduta.tenant.domain.tenant.TenantQueries;
import java.time.*;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// Testcontainers 첫 연결 대기 시간은 Policy 통합 시험과 같다. 운영 연결 제한과 분리한다.
@SpringBootTest(properties = {"spring.data.redis.connect-timeout=3s", "spring.data.redis.timeout=3s"})
@IntegrationTest
@AutoConfigureMockMvc
@Import(RedisTestConfiguration.class)
class TenantQueryIntegrationTest {
    @Autowired
    MockMvc mvc;

    @MockitoSpyBean
    TenantQueries queries;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    RefreshTenantStatus refresh;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JsonMapper json;

    private JsonNode refreshStatus() {
        refresh.execute("001");
        return json.readTree(redis.opsForValue().get("tenant:status:001"));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class QueryTime {
        @Bean
        @Primary
        Clock queryClock() {
            return Clock.fixed(Instant.now().truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
        }

        @Bean
        DatabaseTime databaseTime(Clock clock) {
            // DB 시각과 pod 시각을 다르게 두어 기한 판정에 쓰는 시계를 검증한다.
            return () -> clock.instant().plusSeconds(10);
        }
    }

    @Autowired
    Clock clock;

    @Autowired
    DatabaseTime databaseTime;

    private ResultActions centralDetail() throws Exception {
        return mvc.perform(
                        get("/central/tenant/tenants/001").with(fromGateway().user(UserRole.CENTRAL_MASTER, "central")))
                .andExpect(status().isOk());
    }

    private void reserve(String target, OffsetDateTime effectiveAt) {
        jdbc.sql("""
                INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason)
                VALUES ('001',3,?,'RESERVED',?,'central','test')
                """).params(target, effectiveAt).update();
    }

    @Test
    @DisplayName("F-TNT-08 중앙 MASTER는 예약이 없을 때만 종료를 예약하고 적용 시각 전까지만 교체·취소한다")
    void endActions() throws Exception {
        jdbc.sql("UPDATE tenant SET operation_status='ACTIVE', latest_status_change_no=3 WHERE tenant_id='001'")
                .update();
        String actions = "$.data.availableActions";
        centralDetail().andExpect(jsonPath(actions, hasItem("SCHEDULE_END")));
        var now = OffsetDateTime.now(clock);
        reserve("PAUSED", now.plusSeconds(1));
        centralDetail().andExpect(jsonPath(actions, containsInAnyOrder("EDIT_INFO", "REPLACE_PAUSE", "CANCEL_PAUSE")));
        jdbc.sql("UPDATE status_reservation SET target_status='ENDED' WHERE tenant_id='001'")
                .update();
        centralDetail().andExpect(jsonPath(actions, containsInAnyOrder("EDIT_INFO", "REPLACE_END", "CANCEL_END")));
        jdbc.sql("UPDATE status_reservation SET effective_at=? WHERE tenant_id='001'")
                .param(now)
                .update();
        centralDetail().andExpect(jsonPath(actions, contains("EDIT_INFO")));
    }

    @Test
    @DisplayName("F-TNT-14 활성화 수락으로 적용 번호가 앞서도 종료 예약은 유지하고 정각부터 자산 등록만 막는다")
    void retainedEndReservation() throws Exception {
        var now = databaseTime.now().atOffset(ZoneOffset.UTC);
        reserve("ENDED", now.plusSeconds(1));
        activate();
        String url = "/internal/tenant/tenants/001/status";
        mvc.perform(get(url).with(fromService(STATION, new TenantId("001"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedNo").value(4))
                .andExpect(jsonPath("$.data.latestChangeNo").value(4))
                .andExpect(jsonPath("$.data.reservation.reservationNo").value(3))
                .andExpect(jsonPath("$.data.flags.isAssetRegistrationAllowed").value(true));
        jdbc.sql("UPDATE status_reservation SET effective_at=? WHERE tenant_id='001'")
                .param(now)
                .update();
        mvc.perform(get(url).param("reservationNo", "3").with(fromService(POLICY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operationStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.firstActivatedAt").isString())
                .andExpect(jsonPath("$.data.firstActivatedAt", endsWith("+09:00")))
                .andExpect(jsonPath("$.data.checkedAt", endsWith("+09:00")))
                .andExpect(jsonPath("$.data.reservation.targetStatus").value("ENDED"))
                .andExpect(jsonPath("$.data.reservationResult.status").value("RESERVED"))
                .andExpect(jsonPath("$.data.flags.isRentalAllowed").value(true))
                .andExpect(jsonPath("$.data.flags.isAssetRegistrationAllowed").value(false));
    }

    @Test
    @DisplayName("F-TNT-13 종료 예정 시각이 지나도 Redis에는 활성 상태와 실제 적용 판정값만 남긴다")
    void cachedStatusIgnoresPendingEnd() {
        redis.delete("tenant:status:001");
        reserve("ENDED", databaseTime.now().atOffset(ZoneOffset.UTC).minusSeconds(1));
        activate();
        var data = refreshStatus();
        assertThat(data.path("operationStatus").asString()).isEqualTo("ACTIVE");
        assertThat(data.path("flags").path("isAssetRegistrationAllowed").asBoolean())
                .isTrue();
        assertThat(data.has("reservation")).isFalse();
    }

    private void activate() {
        jdbc.sql("""
                INSERT INTO activation_request(request_id,tenant_id,request_type,status,reason,submitted_by,submitted_at,
                    is_policy_ready,pass_count,return_station_count,rentable_station_count,driver_count,migration_check,
                    handled_by,handled_at,accepted_migration_check)
                VALUES ('req','001','ACTIVATE','ACCEPTED','test','local',now(),true,1,1,1,1,'NOT_TARGET','central',now(),'NOT_TARGET')
                """).update();
        jdbc.sql("""
                INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,change_no,request_id)
                VALUES ('001','ACCEPT','CENTRAL_MASTER','central',4,'req')
                """).update();
        jdbc.sql("""
                INSERT INTO status_history(history_id,tenant_id,applied_no,previous_applied_no,operation_status,applied_at)
                SELECT history_id,tenant_id,4,2,'ACTIVE',now() FROM operation_history WHERE tenant_id='001' AND change_no=4
                """).update();
        jdbc.sql("""
                UPDATE tenant SET operation_status='ACTIVE',latest_status_change_no=4,applied_status_change_no=4 WHERE tenant_id='001'
                """).update();
    }

    private ResultActions localDetail() throws Exception {
        return mvc.perform(get("/admin/tenant/tenants/001")
                        .with(fromGateway()
                                .user(UserRole.TENANT_MASTER, "local")
                                .userTenant(new TenantId("001"))))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-TNT-08 상세에서 지자체 MASTER는 자기 지역이 등록한 중지 예정만 교체하거나 취소할 수 있다")
    void pauseActions() throws Exception {
        jdbc.sql("UPDATE tenant SET operation_status='ACTIVE' WHERE tenant_id='001'")
                .update();
        localDetail().andExpect(jsonPath("$.data.availableActions[0]").value("SCHEDULE_PAUSE"));
        jdbc.sql("""
                INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason)
                VALUES ('001',3,'PAUSED','RESERVED',now()+interval '1 hour','local','test')
                """).update();
        jdbc.sql("""
                INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,change_no,reservation_no)
                VALUES ('001','SCHEDULE','TENANT_MASTER','local',3,3)
                """).update();
        localDetail()
                .andExpect(jsonPath("$.data.availableActions[0]").value("REPLACE_PAUSE"))
                .andExpect(jsonPath("$.data.availableActions[1]").value("CANCEL_PAUSE"));
        jdbc.sql("""
                UPDATE operation_history SET actor_role='CENTRAL_MASTER',actor_id='central',document_no='D1',received_on=current_date
                WHERE tenant_id='001' AND change_no=3
                """).update();
        localDetail().andExpect(jsonPath("$.data.availableActions").isEmpty());
    }

    @Test
    @DisplayName("F-TNT-08 종료 예정 등록 뒤에도 소속 지자체의 대기 요청 취소 작업은 유지한다")
    void cancelWhileEnding() throws Exception {
        jdbc.sql("""
                INSERT INTO activation_request(request_id,tenant_id,request_type,status,reason,submitted_by,submitted_at,
                    is_policy_ready,pass_count,return_station_count,rentable_station_count,driver_count,migration_check)
                VALUES ('request','001','ACTIVATE','PENDING','test','local',now(),true,1,1,1,1,'NOT_TARGET')
                """).update();
        localDetail().andExpect(jsonPath("$.data.availableActions[0]").value("CANCEL_REQUEST"));
        jdbc.sql("""
                INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason)
                VALUES ('001',3,'ENDED','RESERVED',now()+interval '1 hour','central','test')
                """).update();
        localDetail().andExpect(jsonPath("$.data.availableActions[0]").value("CANCEL_REQUEST"));
    }

    @BeforeEach
    void seed() {
        jdbc.sql("""
                INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,
                operation_status,deployment_status,master_issuance_status)
                VALUES ('001','A','100',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED'),
                ('002','B','200',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED')
                """).update();
        jdbc.sql("""
                INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at,checked_at)
                SELECT tenant_id,tenant_id,'DEPLOY','COMPLETED',now(),now() FROM tenant
                """).update();
        jdbc.sql("""
                UPDATE tenant SET current_deployment_job_id=tenant_id,deployment_status='COMPLETED',master_issuance_status='ISSUED',
                operation_status='READY',latest_status_change_no=2,applied_status_change_no=2
                """).update();
        jdbc.sql("""
                INSERT INTO operation_history(tenant_id,operation_type,actor_role,change_no,document_no,received_on)
                VALUES ('001','REGISTER','SYSTEM',1,'DOC-1',current_date),('001','PREPARE','SYSTEM',2,null,null)
                """).update();
        jdbc.sql("""
                INSERT INTO status_history(history_id,tenant_id,applied_no,previous_applied_no,operation_status,applied_at)
                SELECT history_id,tenant_id,change_no,nullif(change_no-1,0),CASE WHEN change_no=1 THEN 'REGISTERED' ELSE 'READY' END,now()
                FROM operation_history ORDER BY change_no
                """).update();
    }

    @Test
    @DisplayName("F-TNT-14 지자체 최신 상태 확인은 종료 예정 시각이 지나면 자산 등록만 차단한다")
    void statusCheck() throws Exception {
        String url = "/internal/tenant/tenants/001/status";
        mvc.perform(get(url).with(fromService(STATION, new TenantId("001"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.flags.isAssetRegistrationAllowed").value(true))
                .andExpect(jsonPath("$.data.reservation").doesNotExist())
                .andExpect(jsonPath("$.data.reservationResult").doesNotExist());
        jdbc.sql("UPDATE tenant SET latest_status_change_no=3 WHERE tenant_id='001'")
                .update();
        jdbc.sql("""
                INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason)
                VALUES ('001',3,'ENDED','RESERVED',now()-interval '1 minute','admin','test')
                """).update();
        mvc.perform(get("/central/tenant/tenants/001").with(fromGateway().user(UserRole.CENTRAL_MASTER, "central")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.flags.isAssetRegistrationAllowed").value(true));
        mvc.perform(get(url).param("reservationNo", "3").with(fromService(POLICY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operationStatus").value("READY"))
                .andExpect(jsonPath("$.data.appliedNo").value(2))
                .andExpect(jsonPath("$.data.flags.isAssetRegistrationAllowed").value(false))
                .andExpect(jsonPath("$.data.reservationResult.status").value("RESERVED"))
                .andExpect(jsonPath("$.data.reservation.targetStatus").value("ENDED"));
    }

    @Test
    @DisplayName("F-TNT-15 지자체 기본 정보 목록 조회와 F-TNT-14 지자체 최신 상태 확인은 다른 지역을 차단한다")
    void scope() throws Exception {
        String url = "/internal/tenant/tenants";
        var station = fromService(STATION, new TenantId("001"));
        mvc.perform(get(url).with(station))
                .andExpect(jsonPath("$.data.totalCount").value(1))
                .andExpect(jsonPath("$.data.tenants[0].tenantId").value("001"));
        mvc.perform(get(url).param("tenantId", "002").with(station)).andExpect(status().isForbidden());
        mvc.perform(get(url).param("tenantId", "01").with(station))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TNT_INVALID_INPUT"));
        mvc.perform(get(url + "/abc/status").with(fromService(POLICY)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TNT_INVALID_INPUT"));
        mvc.perform(get(url + "/001/status").with(fromService(NOTIFICATION)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TNT_CALLER_DENIED"));
        mvc.perform(get(url + "/002/status").with(station)).andExpect(status().isForbidden());
        mvc.perform(get(url).with(fromService(ACCOUNT))).andExpect(status().isForbidden());
        mvc.perform(get(url + "/999/status").with(fromService(POLICY))).andExpect(status().isNotFound());
        mvc.perform(get(url + "/002/status").with(fromService(POLICY))).andExpect(status().isServiceUnavailable());
    }

    @Test
    @DisplayName("F-TNT-10 지자체 선택 목록·지도용 목록에서 운영 중지는 반납용으로만 보인다")
    void maps() throws Exception {
        jdbc.sql("UPDATE tenant SET operation_status='ACTIVE' WHERE tenant_id='001'")
                .update();
        jdbc.sql(
                        "UPDATE tenant SET operation_status='PAUSED',status_reason='test',status_actor_role='CENTRAL_MASTER' WHERE tenant_id='002'")
                .update();
        mvc.perform(get("/tenant/tenants?purpose=MAP").with(fromGateway()))
                .andExpect(jsonPath("$.page.size").value(2))
                .andExpect(jsonPath("$.data[1].isReturnOnly").value(true));
        mvc.perform(get("/tenant/tenants?purpose=SELECT").with(fromGateway()))
                .andExpect(jsonPath("$.page.size").value(1));
        mvc.perform(get("/internal/tenant/selectable-tenants").with(fromService(POLICY)))
                .andExpect(jsonPath("$.data.totalCount").value(1));
        mvc.perform(get("/internal/tenant/selectable-tenants").with(fromService(ACCOUNT)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("F-TNT-10 E1·F-TNT-15 E2 원본 조회 실패 시 API-TNT-01·30·32는 일부 결과나 빈 목록 대신 503을 반환한다")
    void listFailure() throws Exception {
        doThrow(TenantError.TNT_SOURCE_UNAVAILABLE.failure()).when(queries).options(false);
        doThrow(TenantError.TNT_SOURCE_UNAVAILABLE.failure()).when(queries).options(true);
        doThrow(TenantError.TNT_SOURCE_UNAVAILABLE.failure()).when(queries).information(null);
        for (var request : java.util.List.of(
                get("/tenant/tenants?purpose=SELECT").with(fromGateway()),
                get("/tenant/tenants?purpose=MAP").with(fromGateway()),
                get("/internal/tenant/tenants").with(fromService(POLICY)),
                get("/internal/tenant/selectable-tenants").with(fromService(POLICY)))) {
            mvc.perform(request)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("TNT_SOURCE_UNAVAILABLE"))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
    }

    @Test
    @DisplayName("F-TNT-10 API-TNT-01·32 활성 지역 0건은 정상 목록이고 용도 누락·오류는 거절한다")
    void emptyAndInvalidOptions() throws Exception {
        mvc.perform(get("/tenant/tenants?purpose=SELECT").with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.page.size").value(0));
        mvc.perform(get("/internal/tenant/selectable-tenants").with(fromService(POLICY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.checkedAt", endsWith("+09:00")))
                .andExpect(jsonPath("$.data.totalCount").value(0))
                .andExpect(jsonPath("$.data.tenants").isEmpty());
        for (String path : java.util.List.of("/tenant/tenants", "/tenant/tenants?purpose=ALL")) {
            mvc.perform(get(path).with(fromGateway()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("TNT_INVALID_INPUT"));
        }
    }

    @Test
    @DisplayName("F-TNT-14 API-TNT-29 종료 예약 교체·취소 뒤 처리 결과와 현재 유효한 예약을 구분한다")
    void reservationRecovery() throws Exception {
        String url = "/internal/tenant/tenants/001/status";
        var now = databaseTime.now().atOffset(ZoneOffset.UTC);
        reserve("ENDED", now.minusMinutes(1));
        jdbc.sql("UPDATE status_reservation SET status='REPLACED', closed_change_no=4 WHERE tenant_id='001'")
                .update();
        jdbc.sql("""
                INSERT INTO status_reservation(tenant_id,reservation_no,previous_reservation_no,target_status,
                    status,effective_at,requested_by,reason)
                VALUES ('001',4,3,'ENDED','RESERVED',?,'central','test')
                """).param(now.plusHours(1)).update();
        jdbc.sql("UPDATE tenant SET latest_status_change_no=4 WHERE tenant_id='001'")
                .update();
        mvc.perform(get(url).param("reservationNo", "3").with(fromService(ACCOUNT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reservationResult.status").value("REPLACED"))
                .andExpect(jsonPath("$.data.reservationResult.closedChangeNo").value(4))
                .andExpect(jsonPath("$.data.reservation.reservationNo").value(4))
                .andExpect(jsonPath("$.data.flags.isAssetRegistrationAllowed").value(true));
        jdbc.sql(
                        "UPDATE status_reservation SET status='CANCELLED',closed_change_no=5 WHERE tenant_id='001' AND reservation_no=4")
                .update();
        jdbc.sql("UPDATE tenant SET latest_status_change_no=5 WHERE tenant_id='001'")
                .update();
        mvc.perform(get(url).param("reservationNo", "4").with(fromService(ACCOUNT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reservation").doesNotExist())
                .andExpect(jsonPath("$.data.reservationResult.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.appliedNo").value(2))
                .andExpect(jsonPath("$.data.latestChangeNo").value(5));
        mvc.perform(get(url).param("reservationNo", "999").with(fromService(ACCOUNT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reservationResult").doesNotExist());
        mvc.perform(get(url).param("reservationNo", "0").with(fromService(ACCOUNT)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TNT_INVALID_INPUT"));
    }

    @Test
    @DisplayName("F-TNT-10·14 API-TNT-01·29 활성 이력이 있는 종료 지역은 정리 완료 전까지만 반납용으로 보인다")
    void endedMapVisibility() throws Exception {
        redis.delete("tenant:status:001");
        reserve("ENDED", OffsetDateTime.now(clock).minusMinutes(1));
        activate();
        transaction.executeWithoutResult(tx -> {
            jdbc.sql("UPDATE status_reservation SET status='APPLIED',closed_change_no=5 WHERE tenant_id='001'")
                    .update();
            jdbc.sql("""
                    INSERT INTO operation_history(tenant_id,operation_type,actor_role,change_no,reservation_no)
                    VALUES ('001','APPLY','SYSTEM',5,3)
                    """).update();
            jdbc.sql("""
                    INSERT INTO status_history(history_id,tenant_id,applied_no,previous_applied_no,operation_status,applied_at)
                    SELECT history_id,tenant_id,5,4,'ENDED',now() FROM operation_history WHERE tenant_id='001' AND change_no=5
                    """).update();
            jdbc.sql("""
                    UPDATE tenant SET operation_status='ENDED',status_reason='종료',status_actor_role='CENTRAL_MASTER',
                        termination_type='NORMAL',ended_at=now(),latest_status_change_no=5,applied_status_change_no=5
                    WHERE tenant_id='001'
                    """).update();
        });
        String url = "/internal/tenant/tenants/001/status";
        mvc.perform(get(url).param("reservationNo", "3").with(fromService(BILLING)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reservationResult.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.firstActivatedAt").isString())
                .andExpect(jsonPath("$.data.firstActivatedAt", endsWith("+09:00")))
                .andExpect(jsonPath("$.data.checkedAt", endsWith("+09:00")))
                .andExpect(jsonPath("$.data.endedAt").isString())
                .andExpect(jsonPath("$.data.flags.isMapVisible").value(true))
                .andExpect(jsonPath("$.data.flags.isPurchaseAllowed").value(false));
        mvc.perform(get("/tenant/tenants?purpose=MAP").with(fromGateway()))
                .andExpect(jsonPath("$.page.size").value(1))
                .andExpect(jsonPath("$.data[0].tenantId").value("001"))
                .andExpect(jsonPath("$.data[0].isReturnOnly").value(true));
        var ended = refreshStatus();
        assertThat(ended.path("firstActivatedAt").isString()).isTrue();
        assertThat(ended.path("endedAt").isString()).isTrue();
        assertThat(ended.path("endedAt").asString()).endsWith("+09:00");
        assertThat(ended.path("cleanupCompletedAt").isNull()).isTrue();
        assertThat(ended.path("flags").path("isMapVisible").asBoolean()).isTrue();
        jdbc.sql("UPDATE tenant SET cleanup_completed_at=now(),latest_status_change_no=6 WHERE tenant_id='001'")
                .update();
        mvc.perform(get(url).with(fromService(BILLING)))
                .andExpect(jsonPath("$.data.appliedNo").value(5))
                .andExpect(jsonPath("$.data.latestChangeNo").value(6))
                .andExpect(jsonPath("$.data.cleanupCompletedAt").isString())
                .andExpect(jsonPath("$.data.flags.isMapVisible").value(false));
        var cleaned = refreshStatus();
        assertThat(cleaned.path("appliedNo").asLong()).isEqualTo(5);
        assertThat(cleaned.path("latestChangeNo").asLong()).isEqualTo(6);
        assertThat(cleaned.path("cleanupCompletedAt").isString()).isTrue();
        assertThat(cleaned.path("flags").path("isMapVisible").asBoolean(true)).isFalse();
        mvc.perform(get("/tenant/tenants?purpose=MAP").with(fromGateway()))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @DisplayName("F-TNT-15 API-TNT-30 정리 뒤에도 station은 철거 전까지 자기 번호만 대조하고 중앙은 종료 지역도 받는다")
    void stationScopeEndsAtTeardown() throws Exception {
        jdbc.sql("""
                UPDATE tenant SET operation_status='ENDED',status_reason='종료',status_actor_role='CENTRAL_MASTER',
                    termination_type='NORMAL',ended_at=now(),cleanup_completed_at=now() WHERE tenant_id='001'
                """).update();
        jdbc.sql("UPDATE tenant SET tenant_name='A' WHERE tenant_id='002'").update();
        jdbc.sql("""
                INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at)
                VALUES ('remove','001','TEARDOWN','WAITING',now())
                """).update();
        String url = "/internal/tenant/tenants";
        var station = fromService(STATION, new TenantId("001"));
        mvc.perform(get(url).param("tenantId", "001").with(station))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(1))
                .andExpect(jsonPath("$.data.tenants[0].tenantId").value("001"))
                .andExpect(jsonPath("$.data.tenants[0].tenantName").value("A"))
                .andExpect(jsonPath("$.data.tenants[0].infoChangeNo").value(1))
                .andExpect(jsonPath("$.data.checkedAt", endsWith("+09:00")))
                .andExpect(jsonPath("$.data.tenants[0]", aMapWithSize(3)));
        jdbc.sql("UPDATE infrastructure_job SET status='COMPLETED',checked_at=now() WHERE job_id='remove'")
                .update();
        mvc.perform(get(url).with(station))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TNT_TENANT_SCOPE_DENIED"));
        mvc.perform(get(url).with(fromService(STATISTICS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(2))
                .andExpect(jsonPath("$.data.tenants[*].tenantId", containsInAnyOrder("001", "002")));
    }

    @Test
    @DisplayName("F-TNT-08 지자체 목록·상세는 중앙 관리자 목록을 번호순으로 조회하고 잘못된 조건을 거절한다")
    void central() throws Exception {
        var user = fromGateway().user(UserRole.CENTRAL_MASTER, "admin");
        mvc.perform(get("/central/tenant/tenants?size=1").with(user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].tenantId").value("001"))
                .andExpect(jsonPath("$.page.nextCursor").isString());
        mvc.perform(get("/central/tenant/tenants?keyword=B").with(user))
                .andExpect(jsonPath("$.data[0].tenantId").value("002"));
        mvc.perform(get("/central/tenant/tenants?size=101").with(user)).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("F-TNT-14 지자체 최신 상태 확인은 최신 변경 번호보다 앞선 예약을 거절한다")
    void inconsistentReservation() throws Exception {
        jdbc.sql(
                        "INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason) VALUES ('001',8,'ENDED','RESERVED',now(),'admin','test')")
                .update();
        mvc.perform(get("/internal/tenant/tenants/001/status").with(fromService(POLICY)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("TNT_SOURCE_UNAVAILABLE"));
    }

    @Test
    @DisplayName("F-TNT-14 최신 상태 확인, F-TNT-15 기본 정보 목록, F-TNT-10 선택 목록에서 내부 인증 실패는 호출자 거절로 답한다")
    void missingAuth() throws Exception {
        for (String path : java.util.List.of("/tenants/001/status", "/tenants", "/selectable-tenants")) {
            mvc.perform(get("/internal/tenant" + path))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("TNT_CALLER_DENIED"));
            mvc.perform(get("/internal/tenant" + path)
                            .header("X-Internal-Service", "policy")
                            .header("X-Internal-Token", "invalid"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("TNT_CALLER_DENIED"));
        }
    }
}
