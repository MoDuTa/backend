package com.moduta.tenant;

import static com.moduta.common.core.http.ModutaHeaders.REQUEST_ID;
import static com.moduta.common.core.service.ServiceModule.INFRA;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.RedisTestConfiguration;
import java.time.OffsetDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-17 지역 서비스 배포 결과 반영 · API-TNT-33 배포 유효성 확인 */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
@Import(RedisTestConfiguration.class)
class DeploymentEligibilityIntegrationTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    TransactionTemplate transactions;

    @BeforeEach
    void seed() {
        jdbc.sql("""
                INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,
                    operation_status,deployment_status,master_issuance_status)
                VALUES ('001','A','100',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED'),
                       ('002','B','200',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED')
                """).update();
        jdbc.sql("""
                INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at)
                VALUES ('job-a','001','DEPLOY','WAITING',now()), ('job-b','002','DEPLOY','WAITING',now())
                """).update();
        jdbc.sql("UPDATE tenant SET current_deployment_job_id='job-a' WHERE tenant_id='001'")
                .update();
        jdbc.sql("UPDATE tenant SET current_deployment_job_id='job-b' WHERE tenant_id='002'")
                .update();
    }

    private ResultActions getJob(String tenant, String job) throws Exception {
        return mvc.perform(get("/internal/tenant/tenants/{tenant}/deployment-jobs/{job}/eligibility", tenant, job)
                .with(fromService(INFRA).header(REQUEST_ID, "eligibility-245")));
    }

    private OffsetDateTime check(String job, String current, String reason) throws Exception {
        var result = getJob("001", job).andExpect(status().isOk()).andReturn();
        var body = json.readTree(result.getResponse().getContentAsByteArray());
        assertThat(body.propertyNames()).containsExactly("data");
        var data = body.get("data");
        assertThat(data.propertyNames())
                .containsExactlyInAnyOrder(
                        "tenantId", "jobId", "currentJobId", "isExecutable", "reasonCode", "checkedAt");
        assertThat(data.get("tenantId").stringValue()).isEqualTo("001");
        assertThat(data.get("jobId").stringValue()).isEqualTo(job);
        assertThat(data.get("currentJobId")).isEqualTo(json.valueToTree(current));
        assertThat(data.get("reasonCode")).isEqualTo(json.valueToTree(reason));
        assertThat(data.get("isExecutable").isBoolean()).isTrue();
        assertThat(data.get("isExecutable").booleanValue()).isEqualTo(reason == null);
        String time = data.get("checkedAt").stringValue();
        assertThat(time).matches(".*T[0-9:]{8}(\\.[0-9]{1,6})?\\+09:00");
        return OffsetDateTime.parse(time);
    }

    @Test
    @DisplayName("F-TNT-17 현재 대기 배포만 허용하고 중단 요청 직후 재조회하면 새 시각과 중단 사유로 답한다")
    void rechecksCancellation() throws Exception {
        var first = check("job-a", "job-a", null);
        jdbc.sql("UPDATE infrastructure_job SET cancel_requested_at=now() WHERE job_id='job-a'")
                .update();
        assertThat(check("job-a", "job-a", "DEPLOYMENT_CANCELLED")).isAfter(first);
    }

    @Test
    @DisplayName("F-TNT-17 E1 타 관할 작업을 조회해도 해당 지자체의 현재 번호만 반환하고 작업이 없으면 null이다")
    void respectsTenantScope() throws Exception {
        check("job-b", "job-a", "JOB_MISMATCH");
        jdbc.sql("UPDATE tenant SET current_deployment_job_id=NULL WHERE tenant_id='001'")
                .update();
        check("job-b", null, "JOB_MISMATCH");
    }

    @Test
    @DisplayName("F-TNT-17 E1·E3 교체 중에는 커밋 전 스냅샷을 읽고 커밋 후에는 새 작업만 허용한다")
    void rechecksReplacement() throws Exception {
        try (var executor = Executors.newSingleThreadExecutor()) {
            transactions.executeWithoutResult(tx -> {
                jdbc.sql(
                                "UPDATE infrastructure_job SET status='FAILED',checked_at=now(),failure_reason='failure' WHERE job_id='job-a'")
                        .update();
                jdbc.sql(
                                "INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at) VALUES('retry','001','DEPLOY','WAITING',now())")
                        .update();
                jdbc.sql("UPDATE tenant SET current_deployment_job_id='retry' WHERE tenant_id='001'")
                        .update();
                try {
                    executor.submit(() -> check("job-a", "job-a", null)).get(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        }
        check("job-a", "retry", "JOB_MISMATCH");
        check("retry", "retry", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "COMPLETED"})
    @DisplayName("F-TNT-17 E1·E2·E3 실패·완료와 종료·중단이 겹치면 불일치, 대기 아님 순으로 답한다")
    void terminalJob(String status) throws Exception {
        jdbc.sql("""
                UPDATE infrastructure_job SET status=?, checked_at=now(), failure_reason=?, cancel_requested_at=now()
                WHERE job_id='job-a'
                """).params(status, status.equals("FAILED") ? "failure" : null).update();
        end("NORMAL");
        check("old", "job-a", "JOB_MISMATCH");
        check("job-a", "job-a", "JOB_NOT_WAITING");
    }

    private void end(String type) {
        jdbc.sql("""
                UPDATE tenant SET operation_status='ENDED',status_reason='종료',status_actor_role='CENTRAL_MASTER',
                    termination_type=?,ended_at=now(),cleanup_completed_at=now() WHERE tenant_id='001'
                """).param(type).update();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCEL_REGISTRATION", "NORMAL"})
    @DisplayName("F-TNT-17 E2 등록 취소·운영 종료는 중단 요청보다 먼저 판정한다")
    void ended(String type) throws Exception {
        end(type);
        jdbc.sql("UPDATE infrastructure_job SET cancel_requested_at=now() WHERE job_id='job-a'")
                .update();
        check("job-a", "job-a", "TENANT_ENDED");
    }

    @Test
    @DisplayName("F-TNT-17 E2 종료 예정 시각 전과 취소 후에는 허용하고 시각 도래부터 적용 전에도 차단한다")
    void effectiveReservation() throws Exception {
        jdbc.sql("""
                INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason)
                VALUES ('001',2,'ENDED','RESERVED',now()+interval '1 hour','central','종료')
                """).update();
        check("job-a", "job-a", null);
        jdbc.sql("UPDATE status_reservation SET effective_at=now() WHERE tenant_id='001'")
                .update();
        check("job-a", "job-a", "TENANT_ENDED");
        jdbc.sql("UPDATE status_reservation SET status='CANCELLED',closed_change_no=3 WHERE tenant_id='001'")
                .update();
        check("job-a", "job-a", null);
    }

    @Test
    @DisplayName("F-TNT-17 철거 작업 자체는 불일치이며 철거 실패·완료로 배포 차단이 풀리지 않는다")
    void teardown() throws Exception {
        jdbc.sql(
                        "INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at) VALUES ('remove','001','TEARDOWN','WAITING',now())")
                .update();
        check("remove", "job-a", "JOB_MISMATCH");
        check("job-a", "job-a", "TENANT_ENDED");
        jdbc.sql(
                        "UPDATE infrastructure_job SET status='FAILED',checked_at=now(),failure_reason='failure' WHERE job_id='remove'")
                .update();
        check("job-a", "job-a", "TENANT_ENDED");
        jdbc.sql("UPDATE infrastructure_job SET status='COMPLETED',failure_reason=NULL WHERE job_id='remove'")
                .update();
        check("job-a", "job-a", "TENANT_ENDED");
    }

    @Test
    @DisplayName("F-TNT-17 철거 검증 이력이 있는 지자체만 차단한다")
    void decommissionCheck() throws Exception {
        jdbc.sql(
                        "INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status) VALUES('002','GATEWAY','gateway','PENDING')")
                .update();
        check("job-a", "job-a", null);
        jdbc.sql(
                        "INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status) VALUES('001','GATEWAY','gateway','PENDING')")
                .update();
        check("job-a", "job-a", "TENANT_ENDED");
    }

    @Test
    @DisplayName("API-TNT-33 잘못된 지자체·작업 번호는 400, 미등록 지자체는 404로 구분한다")
    void invalidOrMissing() throws Exception {
        getJob("000", "job-a")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TNT_INVALID_INPUT"));
        getJob("001", "bad.id")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TNT_INVALID_INPUT"));
        getJob("003", "job-a")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TNT_TENANT_NOT_FOUND"));
    }

    @Test
    @DisplayName("API-TNT-33 DB 조회 장애는 작업 없음과 구별해 503으로 답한다")
    void databaseFailure() {
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.sql("SET LOCAL search_path = pg_catalog").update();
            try {
                getJob("001", "job-a")
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(jsonPath("$.code").value("TNT_SOURCE_UNAVAILABLE"))
                        .andExpect(jsonPath("$.data").doesNotExist());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
    }
}
