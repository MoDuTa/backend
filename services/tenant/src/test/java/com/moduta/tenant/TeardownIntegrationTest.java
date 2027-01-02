package com.moduta.tenant;

import static com.moduta.common.core.http.ModutaHeaders.REQUEST_ID;
import static com.moduta.common.core.service.ServiceModule.INFRA;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static com.moduta.tenant.RentalHandoverCheckTest.DATA;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.*;
import com.moduta.tenant.api.internal.RentalRefreshAfterResponse;
import com.moduta.tenant.application.tenant.*;
import com.moduta.tenant.domain.tenant.GatewayEvidence.*;
import com.moduta.tenant.domain.tenant.RentalHandoverCheck;
import com.moduta.tenant.infra.client.RentalHandoverClient;
import com.moduta.tenant.infra.event.consume.TenantLifecycleHandler;
import jakarta.servlet.ServletRequestEvent;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.*;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-12 정리 확인 · 두 Pod는 각각 독립 트랜잭션으로 실행한다. */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
@Import(RedisTestConfiguration.class)
class TeardownIntegrationTest {
    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    RecordGatewayEvidence evidence;

    @Autowired
    VerifyTeardownObservation observations;

    @Autowired
    ApproveTeardown approve;

    @Autowired
    GetRentalHandoverCheck handover;

    @Autowired
    RentalRefreshAfterResponse listener;

    @Autowired
    RequestTeardownResult resend;

    @Autowired
    TenantLifecycleHandler events;

    @MockitoBean
    RentalHandoverClient rental;

    @MockitoBean
    DatabaseTime time;

    private static final Instant NOW = Instant.parse("2027-01-15T02:00:00Z");
    private static final String CHECKED = "2027-01-15T11:10:02.123456+09:00";
    private static final String JOB = "infrastructure_job WHERE job_type='TEARDOWN'";
    private static final String REQUEST = "outbox_event WHERE event_type='EV-TNT-06'";
    private static final String RESEND = "outbox_event WHERE event_type='EV-TNT-08'";

    @BeforeEach
    void seed() {
        when(time.now()).thenReturn(NOW);
        when(rental.current("001")).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return ApiResponse.of(json.readTree(DATA));
        });
        transactions.executeWithoutResult(s -> {
            jdbc.sql("""
                INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,
                    operation_status,deployment_status,master_issuance_status,latest_status_change_no)
                VALUES ('001','A','100',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED',2),
                       ('002','B','200',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED',2)
                """).update();
            jdbc.sql("""
                INSERT INTO operation_history(history_id,tenant_id,operation_type,actor_role,change_no,document_no,received_on)
                OVERRIDING SYSTEM VALUE VALUES (13,'001','REGISTER','SYSTEM',1,'DOC-1',current_date),
                                               (14,'002','REGISTER','SYSTEM',1,'DOC-2',current_date)
                """).update();
            jdbc.sql("""
                INSERT INTO status_history(history_id,tenant_id,applied_no,previous_applied_no,operation_status,applied_at)
                VALUES (13,'001',1,null,'REGISTERED','2025-12-19T03:00:00+09:00'), (14,'002',1,null,'REGISTERED','2025-12-19T03:00:00+09:00')
                """).update();
            jdbc.sql("""
                INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason)
                VALUES ('001',2,'ENDED','RESERVED','2025-12-19T03:00:00+09:00','central','종료'),('002',2,'ENDED','RESERVED','2025-12-19T03:00:00+09:00','central','종료')
                """).update();
            jdbc.sql("UPDATE status_reservation SET status='APPLIED',closed_change_no=3")
                    .update();
            jdbc.sql("""
                INSERT INTO operation_history(history_id,tenant_id,operation_type,actor_role,reservation_no,change_no)
                OVERRIDING SYSTEM VALUE VALUES (11,'001','APPLY','SYSTEM',2,3),(12,'002','APPLY','SYSTEM',2,3)
                """).update();
            jdbc.sql("""
                INSERT INTO status_history(history_id,tenant_id,applied_no,previous_applied_no,operation_status,applied_at)
                VALUES (11,'001',3,1,'ENDED','2025-12-19T03:00:00+09:00'), (12,'002',3,1,'ENDED','2025-12-19T03:00:00+09:00')
                """).update();
            jdbc.sql("""
                UPDATE tenant SET operation_status='ENDED',ended_at='2025-12-19T03:00:00+09:00',cleanup_completed_at='2025-12-19T03:00:00+09:00',termination_type='NORMAL',
                  status_actor_role='CENTRAL_MASTER',status_reason='종료',latest_status_change_no=3,applied_status_change_no=3
                """).update();
        });
        jdbc.sql("""
            INSERT INTO infrastructure_job(tenant_id,job_id,job_type,status,requested_at,checked_at)
            VALUES ('001','deploy','DEPLOY','COMPLETED','2025-12-10 09:00+09','2025-12-10 09:30+09')
            """).update();
        jdbc.sql(
                        "UPDATE tenant SET deployment_status='COMPLETED',current_deployment_job_id='deploy' WHERE tenant_id='001'")
                .update();
        jdbc.sql("""
            INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,evidence_ref,checked_at)
            VALUES ('001','HANDOVER','SCOPES','PASS','[3, [["org", "migration"]]]','2025-12-19 05:00+09')
            """).update();
        jdbc.sql("""
            INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,evidence_ref,checked_at,deadline_on)
            SELECT '001',kind,target,'PASS','proof','2025-12-19 05:00+09','2025-12-19'
            FROM (VALUES ('HANDOVER','ALL'),('PRESERVE','ALL'),('MILEAGE','MILEAGE'),('STATISTICS','RENTAL')) v(kind,target)
            """).update();
        jdbc.sql("""
            INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,evidence_ref,checked_at,
              end_applied_no,legacy_org_id,migration_id,handover_count,list_version,guidance_count,is_handover_verified,is_list_verified)
            VALUES ('001','ACCOUNT_PROOF','ACCOUNT','PASS','receipt','2025-12-19 05:00+09',3,'org','migration',0,1,0,true,true)
            """).update();
        jdbc.sql("""
            INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,evidence_ref,checked_at)
            SELECT '001','READBACK',jsonb_build_array('MIGRATION',3,'org','migration',service,work)::text,
              'PASS','proof','2025-12-19 05:00+09'
            FROM (VALUES ('BILLING','MIGRATION'),('PAYMENT','MIGRATION'),('RENTAL','MIGRATION'),
              ('MILEAGE','MIGRATION'),('MILEAGE','ADJUSTMENT')) v(service,work)
            """).update();
    }

    @Test
    @DisplayName("F-TNT-12 기관 전체 누락은 거절하고 양쪽이 명시한 빈 범위만 통과한다")
    void noScopes() {
        jdbc.sql("DELETE FROM decommission_check_history WHERE check_type IN ('ACCOUNT_PROOF','READBACK')")
                .update();
        var a = verified("A", 20);
        assertThat(observations.execute(a)).isEmpty();
        jdbc.sql("UPDATE decommission_check_history SET evidence_ref='[3, []]' WHERE target_key='SCOPES'")
                .update();
        assertThat(observations.execute(a)).isPresent();
    }

    @Test
    @DisplayName("F-TNT-12 배포 확인 불가·미배포 주장·시간 역전은 승인하지 않는다")
    void incompleteDeployment() {
        jdbc.sql("UPDATE tenant SET current_deployment_job_id=null WHERE tenant_id='001'")
                .update();
        var a = verified("A", 20);
        assertThat(observations.execute(a)).isEmpty();
        assertThat(approve.execute(new Observation(new Key("001", 3, "A", null), "test", "v1", a.results(), NOW), null))
                .isEmpty();
        jdbc.sql(
                        "UPDATE tenant SET current_deployment_job_id='deploy',cleanup_completed_at='2025-12-19 06:30+09' WHERE tenant_id='001'")
                .update();
        assertThat(observations.execute(a)).isEmpty();
        assertThat(count(REQUEST)).isZero();
    }

    @Test
    @DisplayName("F-TNT-12 독립 관측 충돌 뒤 같은 증빙으로 재시도해도 승인하지 않는다")
    void disagreement() {
        var a = verified("A", 20);
        assertThat(observations.execute(
                        new Observation(a.key(), a.observationId(), "other", a.results(), a.verifiedAt())))
                .isEmpty();
        assertThat(observations.execute(a)).isEmpty();
        assertThat(count(JOB)).isZero();
        verifyNoInteractions(rental);
    }

    @Test
    @DisplayName("API-TNT-34 무효화 통지보다 먼저 같은 차수의 증빙이 교체돼도 기존 승인을 재사용하지 않는다")
    void changed() throws Exception {
        var job = observations.execute(verified("A", 20)).orElseThrow();
        approved(job, "A");
        var b = verified("B", 10);
        denied("001", job, "TEARDOWN_CONDITIONS_NOT_MET");
        assertThat(observations.execute(b)).isEmpty();
        denied("001", job, "REAPPROVAL_REQUIRED");
        when(rental.current("001")).thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"));
        assertThat(approve.execute(b, job)).isEmpty();
        denied("001", job, "TEARDOWN_CONDITIONS_NOT_MET");
        verify(rental, times(2)).current("001");
        assertThat(count("teardown_approval")).isOne();
    }

    @Test
    @DisplayName("API-TNT-34 자정을 넘긴 정상 기록과 DB 장애를 구분하고 같은 요청에서 재시도하지 않는다")
    void midnight() throws Exception {
        var midnight = Instant.parse("2027-01-15T15:00:00Z");
        when(time.now()).thenReturn(midnight.minusSeconds(1));
        var job = observations.execute(verified("A", 20)).orElseThrow();
        when(time.now()).thenReturn(midnight);
        denied("001", job, "RENTAL_CHECK_STALE");
        clearInvocations(time);
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("unavailable"))
                .when(time)
                .now();
        getApproval("001", job)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("TNT_SOURCE_UNAVAILABLE"));
        verify(time).now();
        verify(rental).current("001");
    }

    @Test
    @DisplayName("F-TNT-12 대기 배포의 CANCELLED와 미배포 주장만으로 철거하지 않는다")
    void cancelled() {
        jdbc.sql("""
            INSERT INTO infrastructure_job(tenant_id,job_id,job_type,status,requested_at,cancel_requested_at)
            VALUES ('002','cancel','DEPLOY','WAITING',now(),now())
            """).update();
        jdbc.sql(
                        "UPDATE tenant SET current_deployment_job_id='cancel',termination_type='CANCEL_REGISTRATION' WHERE tenant_id='002'")
                .update();
        jdbc.sql("""
            INSERT INTO deployment_cancel_request(request_event_id,job_id,requested_at,result,checked_at)
            SELECT gen_random_uuid(),job_id,cancel_requested_at,'CANCELLED',now() FROM infrastructure_job WHERE job_id='cancel'
            """).update();
        var key = new Key("002", 3, "never", null);
        var pods = List.of("a", "b").stream()
                .map(uid -> new Pod(
                        uid, "v1", 410, 0, true, 409, "RNT_DETAIL_NOT_SWITCHED", true, "2027-01-15T10:00:00+09:00"))
                .toList();
        evidence.execute(key, new Completion(Type.NEVER_DEPLOYED, "obs", "claim", pods, NOW));
        assertThat(observations.execute(new Observation(key, "obs", "v1", Set.copyOf(pods), NOW)))
                .isEmpty();
        assertThat(count(JOB)).isZero();
        assertThat(count("infrastructure_job WHERE job_id='cancel' AND status='WAITING'"))
                .isOne();
        verifyNoInteractions(rental);
    }

    @ParameterizedTest
    @EnumSource(
            value = Type.class,
            names = {"ZERO_HISTORY", "EXPIRED_ONLY", "WITHDRAWN_ONLY"})
    @DisplayName("F-TNT-12 중앙의 예상 404는 실제 전환과 유형이 일치할 때만 승인한다")
    void expectedMissing(Type type) throws Exception {
        var data = (tools.jackson.databind.node.ObjectNode) json.readTree(DATA);
        data.put("hasViewableRides", false).put("hasLinkedRides", type == Type.EXPIRED_ONLY);
        if (type == Type.ZERO_HISTORY) data.put("sourceCount", 0).put("receivedCount", 0);
        for (String role : List.of("citizen", "tenantAdmin", "centralAdmin"))
            if (type == Type.ZERO_HISTORY || (role.equals("citizen") && type == Type.WITHDRAWN_ONLY))
                ((tools.jackson.databind.node.ObjectNode)
                                data.path("queryResults").path(role))
                        .put("checkedCount", 0);
        when(rental.current("001")).thenReturn(ApiResponse.of(data));
        var key = new Key("001", 3, "A", 1L);
        var pods = List.of("a", "b").stream()
                .map(uid ->
                        new Pod(uid, "v1", 410, 0, true, 404, "RNT_RIDE_NOT_FOUND", true, "2027-01-15T10:00:00+09:00"))
                .toList();
        evidence.execute(key, new Completion(type, "obs", null, pods, NOW.minusSeconds(60)));
        var job = observations
                .execute(new Observation(key, "obs", "v1", Set.copyOf(pods), NOW.minusSeconds(60)))
                .orElseThrow();
        approved(job, "A");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 OBSERVE는 정상 종료마다 결과 하나만 남기고 불일치 증빙과 기존 작업을 재승인하지 않는다")
    void observationResults(@TempDir Path dir, CapturedOutput output) throws Exception {
        var file = dir.resolve("SYNTHETIC_FILE.json");
        var runner = new TeardownApplication(observations, approve);
        ReflectionTestUtils.setField(runner, "observationFile", file.toString());
        var a = verified("SYNTHETIC_A", 20);
        observe(
                runner,
                file,
                new Observation(
                        new Key("001", 3, "SYNTHETIC_MISSING", 1L),
                        a.observationId(),
                        "v1",
                        a.results(),
                        a.verifiedAt()));
        observe(
                runner,
                file,
                new Observation(a.key(), a.observationId(), "SYNTHETIC_VERSION", a.results(), a.verifiedAt()));
        observe(runner, file, a);
        verifyNoInteractions(rental);
        assertThat(count("decommission_check_history WHERE check_type='GATEWAY' AND status='FAIL'"))
                .isOne();

        var b = verified("SYNTHETIC_B", 10);
        when(rental.current("001"))
                .thenThrow(RemoteCallException.noResponse("rental.central", new TimeoutException("SYNTHETIC_DETAIL")))
                .thenReturn(ApiResponse.of(json.readTree(DATA)));
        observe(runner, file, b);
        assertThat(count(JOB)).isZero();
        observe(runner, file, b);
        assertThat(count(JOB)).isOne();
        when(time.now()).thenReturn(NOW.plusSeconds(120));
        evidence.execute(b.key(), new Invalidation(Reason.POD_REPLACED, NOW.plusSeconds(30)));
        observe(runner, file, verified("SYNTHETIC_C", NOW.plusSeconds(60)));
        assertThat(count("teardown_approval")).isOne();
        assertThat(count(REQUEST)).isOne();
        verify(rental, times(2)).current("001");

        assertThat(output.getAll())
                .contains("API-RNT-55 reason=NO_RESPONSE")
                .doesNotContain("SYNTHETIC_", "X-Internal-Token");
        String marker = "F-TNT-12 OBSERVE result=";
        assertThat(output.getAll()
                        .lines()
                        .filter(line -> line.contains(marker))
                        .map(line -> line.substring(line.indexOf(marker) + marker.length())))
                .containsExactly("HELD", "MISMATCH", "MISMATCH", "HELD", "APPROVED", "EXISTING_JOB");
    }

    private void observe(TeardownApplication runner, Path file, Observation observation) throws Exception {
        Files.writeString(file, json.writeValueAsString(observation));
        runner.run(new DefaultApplicationArguments(
                "OBSERVE", "001", observation.key().evidenceId()));
    }

    @Test
    @DisplayName("F-TNT-12 일회성 관측과 명시적 재승인을 분리하고 입력과 다른 작업은 보류한다")
    void runner(@TempDir Path dir) throws Exception {
        var file = dir.resolve("observation.json");
        var runner = new TeardownApplication(observations, approve);
        ReflectionTestUtils.setField(runner, "observationFile", file.toString());
        var a = verified("A", 20);
        observe(runner, file, a);
        var job = value("SELECT job_id FROM " + JOB);
        evidence.execute(a.key(), new Invalidation(Reason.POD_REPLACED, NOW.minusSeconds(800)));
        observe(runner, file, verified("B", 10));
        denied("001", job, "REAPPROVAL_REQUIRED");
        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments("REAPPROVE", "001", "A", job)))
                .isInstanceOf(IllegalArgumentException.class);
        runner.run(new DefaultApplicationArguments("REAPPROVE", "001", "B", job));
        approved(job, "B");
    }

    @Test
    @DisplayName("API-TNT-34 인프라 모의 호출은 지연·통신 장애·오류·응답 이상·관측 변경 시 보류하고 이전 승인을 재사용하지 않는다")
    void simulatedInfra() throws Exception {
        var a = verified("A", 20);
        String job = observations.execute(a).orElseThrow();
        var valid = response("001", job);
        var infra = new FakeDeployer(job);
        assertThat(infra.mayStart(() -> valid, 0, "A", true, true, NOW.plusSeconds(30)))
                .isTrue();
        assertThat(infra.mayStart(() -> valid, 3001, "A", true, true, NOW)).isFalse();
        assertThat(infra.mayStart(() -> valid, 0, "A", true, true, NOW.plusSeconds(31)))
                .isFalse();
        assertThat(infra.mayStart(() -> valid, 0, "A", false, true, NOW)).isFalse();
        assertThat(infra.mayStart(() -> valid, 0, "A", true, false, NOW)).isFalse();
        assertThat(infra.mayStart(() -> valid, 0, "B", true, true, NOW)).isFalse();
        assertThat(infra.mayStart(() -> json.createObjectNode(), 0, "A", true, true, NOW))
                .isFalse();
        assertThat(infra.mayStart(
                        () -> {
                            throw new java.io.IOException("connection");
                        },
                        0,
                        "A",
                        true,
                        true,
                        NOW))
                .isFalse();
        for (int code : List.of(403, 503)) {
            assertThat(infra.mayStart(
                            () -> {
                                throw new java.io.IOException("HTTP " + code);
                            },
                            0,
                            "A",
                            true,
                            true,
                            NOW))
                    .isFalse();
        }
        evidence.execute(a.key(), new Invalidation(Reason.POD_REPLACED, NOW));
        assertThat(infra.mayStart(() -> response("001", job), 0, "A", true, true, NOW))
                .isFalse();
        assertThat(infra.calls).isEqualTo(11);
    }

    // 인프라 계약 시험용. 실제 네트워크·자원과 연결하지 않고 매번 한 응답만 판단한다.
    private static final class FakeDeployer {
        final String job;
        int calls;

        FakeDeployer(String job) {
            this.job = job;
        }

        boolean mayStart(
                Callable<JsonNode> get, long elapsedMs, String evidenceId, boolean notified, boolean known, Instant now)
                throws Exception {
            try {
                calls++;
                var data = get.call();
                if (elapsedMs > 3000
                        || !notified
                        || !known
                        || !data.path("isApproved").isBoolean()
                        || !data.path("isApproved").asBoolean()
                        || !data.path("reasonCode").isNull()
                        || !"001".equals(data.path("tenantId").asString(""))
                        || !job.equals(data.path("jobId").asString(""))
                        || !evidenceId.equals(data.path("evidenceId").asString(""))
                        || data.path("endAppliedNo").asInt() != 3
                        || data.path("verifyRound").asInt() != 1) return false;
                var at = OffsetDateTime.parse(data.path("checkedAt").asString()).toInstant();
                return !now.isBefore(at) && !now.isAfter(at.plusSeconds(30));
            } catch (java.io.IOException | java.time.format.DateTimeParseException ex) {
                return false;
            }
        }
    }

    @Test
    @DisplayName("F-TNT-12 재승인 중 독립 자료가 바뀌면 이전 파일로 되돌려도 승인할 수 없다")
    void changedObservationAtReapproval() throws Exception {
        var a = verified("A", 20);
        var job = observations.execute(a).orElseThrow();
        evidence.execute(a.key(), new Invalidation(Reason.CONFIG_CHANGED, NOW.minusSeconds(1100)));
        var b = verified("B", 10);
        observations.execute(b);
        assertThat(approve.execute(
                        new Observation(b.key(), b.observationId(), "other", b.results(), b.verifiedAt()), job))
                .isEmpty();
        assertThat(approve.execute(b, job)).isEmpty();
        denied("001", job, "EVIDENCE_INVALIDATED");
    }

    @Test
    @DisplayName("F-TNT-12 전환 이후 최초 이관 검증과 보존의 새 실패는 각각 철거를 막는다")
    void lateReadback() {
        var a = verified("A", 20);
        jdbc.sql("UPDATE decommission_check_history SET checked_at='2025-12-19 06:01+09' WHERE check_type='READBACK'")
                .update();
        assertThat(observations.execute(a)).isEmpty();
        jdbc.sql("UPDATE decommission_check_history SET checked_at='2025-12-19 05:00+09' WHERE check_type='READBACK'")
                .update();
        jdbc.sql(
                        "INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,checked_at) VALUES('001','PRESERVE','ALL','FAIL','2025-12-19 05:30+09')")
                .update();
        assertThat(observations.execute(a)).isEmpty();
        assertThat(count(JOB)).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-TNT-12 전환 뒤 보존 확인 시각은 인프라 최종 확인과 같을 때까지 인정한다")
    void preservationAtFinalCheck(boolean late) {
        var a = verified("A", 20);
        var checked = late ? a.verifiedAt().plusNanos(1000) : a.verifiedAt();
        jdbc.sql("""
            INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,evidence_ref,checked_at)
            VALUES ('001','PRESERVE','ALL','PASS','proof',?)
            """).param(checked.atOffset(ZoneOffset.UTC)).update();
        assertThat(observations.execute(a).isPresent()).isEqualTo(!late);
        assertThat(count(REQUEST)).isEqualTo(late ? 0 : 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HANDOVER", "ACCOUNT_PROOF", "READBACK"})
    @DisplayName("F-TNT-12 D-TNT-49 전환 전 통과 뒤 재대조 실패·전환 직후 통과는 새 증빙으로도 보류한다")
    void recheckAcrossSwitch(String kind) {
        var old = verified("A", 20);
        evidence.execute(old.key(), new Invalidation(Reason.CONFIG_CHANGED, NOW.minusSeconds(900)));
        var replacement = verified("B", 10);
        // 기존 통과 이력은 남겨 두고 같은 대상의 최신 시도만 바꾼다. 전환은 한국 시각 06:00이다.
        appendCheck(kind, "FAIL", "05:59:59");
        assertThat(observations.execute(replacement)).isEmpty();
        appendCheck(kind, "PASS", "06:00:00.000001");
        assertThat(observations.execute(replacement)).isEmpty();
        appendCheck(kind, "FAIL", "06:00:01");
        assertThat(observations.execute(replacement)).isEmpty();
        assertThat(count(JOB)).isZero();
        assertThat(count(REQUEST)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"HANDOVER", "ACCOUNT_PROOF", "READBACK"})
    @DisplayName("F-TNT-12 전환과 같은 시각의 최신 통과는 최초 승인에 쓸 수 있다")
    void recheckAtSwitch(String kind) {
        appendCheck(kind, "PASS", "06:00:00");
        assertThat(observations.execute(verified("B", 10))).isPresent();
        assertThat(count(REQUEST)).isOne();
    }

    private void appendCheck(String kind, String status, String at) {
        jdbc.sql("""
            INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,evidence_ref,checked_at,
              end_applied_no,legacy_org_id,migration_id,handover_count,list_version,guidance_count,is_handover_verified,is_list_verified)
            SELECT tenant_id,check_type,target_key,?,evidence_ref,?,
              end_applied_no,legacy_org_id,migration_id,handover_count,list_version,guidance_count,is_handover_verified,is_list_verified
            FROM decommission_check_history WHERE tenant_id='001' AND check_type=? ORDER BY check_id LIMIT 1
            """)
                .params(status, OffsetDateTime.parse("2025-12-19T" + at + "+09:00"), kind)
                .update();
    }

    private Pod pod(String uid) {
        return new Pod(uid, "v1", 410, 0, true, 200, null, true, "2027-01-15T10:00:00+09:00");
    }

    private Observation verified(String id, int minutes) {
        return verified(id, NOW.minusSeconds(minutes * 60L));
    }

    private Observation verified(String id, Instant at) {
        var key = new Key("001", 3, id, 1L);
        evidence.execute(key, new Completion(Type.WITH_HISTORY, "obs-" + id, null, List.of(pod("a"), pod("b")), at));
        return new Observation(key, "obs-" + id, "v1", Set.of(pod("a"), pod("b")), at);
    }

    private int count(String from) {
        return jdbc.sql("SELECT count(*) FROM " + from).query(Integer.class).single();
    }

    private String value(String sql) {
        return jdbc.sql(sql).query(String.class).single();
    }

    private ResultActions getApproval(String id, String job) throws Exception {
        return mvc.perform(get("/internal/tenant/tenants/{id}/teardown-jobs/{job}/approval", id, job)
                .with(fromService(INFRA).header(REQUEST_ID, "teardown-262")));
    }

    private JsonNode response(String id, String job) throws Exception {
        return response(id, job, getApproval(id, job));
    }

    private JsonNode response(String id, String job, ResultActions result) throws Exception {
        var body = json.readTree(result.andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray());
        assertThat(body.propertyNames()).containsExactly("data");
        var data = body.get("data");
        assertThat(data.propertyNames())
                .containsExactlyInAnyOrder(
                        "tenantId",
                        "jobId",
                        "isApproved",
                        "evidenceId",
                        "endAppliedNo",
                        "verifyRound",
                        "reasonCode",
                        "checkedAt");
        assertThat(data.get("tenantId").stringValue()).isEqualTo(id);
        assertThat(data.get("jobId").stringValue()).isEqualTo(job);
        assertThat(data.get("isApproved").isBoolean()).isTrue();
        assertThat(data.get("checkedAt").stringValue()).endsWith("+09:00");
        return data;
    }

    private MvcResult denied(String id, String job, String reason) throws Exception {
        var result = getApproval(id, job);
        var data = response(id, job, result);
        assertThat(data.get("isApproved").asBoolean()).isFalse();
        assertThat(data.get("reasonCode").stringValue()).isEqualTo(reason);
        for (var key : List.of("evidenceId", "endAppliedNo", "verifyRound"))
            assertThat(data.get(key).isNull()).isTrue();
        return result.andReturn();
    }

    private void approved(String job, String proof) throws Exception {
        var data = response("001", job);
        assertThat(data.get("isApproved").asBoolean()).isTrue();
        assertThat(data.get("reasonCode").isNull()).isTrue();
        assertThat(data.get("evidenceId").stringValue()).isEqualTo(proof);
        assertThat(data.get("endAppliedNo").longValue()).isEqualTo(3);
        assertThat(data.get("verifyRound").longValue()).isOne();
    }

    private void race(Runnable a, Runnable b) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CyclicBarrier(2);
            List<Future<?>> tasks = new ArrayList<>();
            for (Runnable task : List.of(a, b))
                tasks.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    task.run();
                    return null;
                }));
            for (var task : tasks) task.get(20, TimeUnit.SECONDS);
        }
    }

    @Test
    @DisplayName("F-TNT-12·API-TNT-34 두 Pod의 마지막 관측 대조와 재승인 경합에도 명령은 최초 한 건이다")
    void approval() throws Exception {
        var a = verified("A", 20);
        assertThat(approve.execute(a, null)).isEmpty();
        assertThat(count(JOB)).isZero();
        race(() -> observations.execute(a), () -> observations.execute(a));
        String job = value("SELECT job_id FROM " + JOB);
        assertThat(count(REQUEST
                        + " AND message_key='001' AND tenant_id='001' AND payload->>'jobType'='TEARDOWN' AND payload->>'jobId'='"
                        + job + "'"))
                .isOne();
        approved(job, "A");
        denied("002", job, "JOB_MISMATCH");
        denied("001", "other", "JOB_MISMATCH");
        evidence.execute(a.key(), new Invalidation(Reason.POD_REPLACED, NOW.minusSeconds(1100)));
        denied("001", job, "EVIDENCE_INVALIDATED");
        var b = verified("B", 10);
        assertThat(observations.execute(b)).isEmpty();
        denied("001", job, "REAPPROVAL_REQUIRED");
        assertThat(approve.execute(b, "wrong")).isEmpty();
        assertThat(approve.execute(a, job)).isEmpty();
        assertThat(count("teardown_approval")).isOne();
        race(() -> approve.execute(b, job), () -> approve.execute(b, job));
        approved(job, "B");
        assertThat(count("teardown_approval")).isEqualTo(2);
        assertThat(count(JOB + " AND status='WAITING'")).isOne();
        assertThat(count(REQUEST)).isOne();
        assertThatThrownBy(() -> jdbc.sql("UPDATE teardown_approval SET approved_at=now()")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
        evidence.execute(b.key(), new Invalidation(Reason.CONFIG_CHANGED, NOW));
        denied("001", job, "EVIDENCE_INVALIDATED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"HANDOVER", "PRESERVE", "ACCOUNT_PROOF", "READBACK", "MILEAGE", "STATISTICS"})
    @DisplayName("F-TNT-12 선행 조건 누락 또는 마지막 시도 실패면 작업과 EV-TNT-06이 없다")
    void incomplete(String kind) {
        jdbc.sql(
                        "DELETE FROM decommission_check_history WHERE check_id=(SELECT max(check_id) FROM decommission_check_history WHERE check_type=?)")
                .param(kind)
                .update();
        assertThat(observations.execute(verified("A", 20))).isEmpty();
        assertThat(count(JOB)).isZero();
        assertThat(count(REQUEST)).isZero();
    }

    @Test
    @DisplayName("API-TNT-34 증빙 없음과 무효화 구분, 미등록과 유효하지 않은 경로는 오류")
    void missing() throws Exception {
        jdbc.sql(
                        "INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at) VALUES ('job','001','TEARDOWN','WAITING',now())")
                .update();
        denied("001", "job", "JOB_MISMATCH");
        jdbc.sql("""
            INSERT INTO decommission_check_history(tenant_id,job_id,check_type,target_key,status)
            VALUES ('001','job','FINAL','INFRA','PENDING')
            """).update();
        denied("001", "job", "EVIDENCE_MISSING");
        getApproval("003", "job")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TNT_TENANT_NOT_FOUND"));
        getApproval("000", "job").andExpect(status().isBadRequest());
        getApproval("001", "job!").andExpect(status().isBadRequest());
        verifyNoInteractions(rental);
    }

    @Test
    @DisplayName("API-TNT-34 같은 날 10분 경계와 단순 만료, 최신 시도 실패·무효화 우선순위")
    void stale() throws Exception {
        var proof = verified("A", 20);
        var job = observations.execute(proof).orElseThrow();
        when(time.now()).thenReturn(NOW.plusSeconds(600));
        approved(job, "A");
        when(time.now()).thenReturn(NOW.plusSeconds(601));
        denied("001", job, "RENTAL_CHECK_STALE");
        jdbc.sql(
                        "INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status) VALUES('001','PRESERVE','ALL','PENDING')")
                .update();
        denied("001", job, "TEARDOWN_CONDITIONS_NOT_MET");
        evidence.execute(proof.key(), new Invalidation(Reason.HISTORY_ACCESS_CHANGED, NOW));
        denied("001", job, "EVIDENCE_INVALIDATED");
        verify(rental).current("001");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("API-TNT-34 D-TNT-60 대체 증빙 대조 뒤 10분 초과·한국 자정과 갱신 실패·성공 모두 명시적 재승인을 기다린다")
    void pendingReapproval(boolean midnight) throws Exception {
        var start = midnight ? Instant.parse("2027-01-15T14:59:00Z") : NOW;
        when(time.now()).thenReturn(start);
        var a = verified("A", 20);
        var job = observations.execute(a).orElseThrow();
        when(time.now()).thenReturn(start.plusSeconds(1));
        evidence.execute(a.key(), new Invalidation(Reason.POD_REPLACED, start.plusSeconds(1)));
        denied("001", job, "EVIDENCE_INVALIDATED");
        when(time.now()).thenReturn(start.plusSeconds(2));
        var b = verified("B", start.plusSeconds(2));
        assertThat(observations.execute(b)).isEmpty();
        var lastValid = start.plusSeconds(midnight ? 59 : 600);
        when(time.now()).thenReturn(lastValid);
        denied("001", job, "REAPPROVAL_REQUIRED");
        var expired = lastValid.plusSeconds(1);
        when(time.now()).thenReturn(expired);
        var stale = denied("001", job, "EVIDENCE_INVALIDATED");
        verify(rental).current("001");

        when(rental.current("001"))
                .thenThrow(RemoteCallException.noResponse("rental.central", new TimeoutException()))
                .thenReturn(ApiResponse.of(json.readTree(DATA)));
        var failed = refreshAfterResponse(stale, RentalHandoverCheck.Status.FAILED);
        assertThat(failed.rentalCheckedAt()).isEqualTo(start);
        var retry = denied("001", job, "EVIDENCE_INVALIDATED");
        when(time.now()).thenReturn(expired.plusSeconds(1));
        var recovered = refreshAfterResponse(retry, RentalHandoverCheck.Status.CHECKED);
        assertThat(recovered.rentalCheckedAt()).isEqualTo(expired.plusSeconds(1));
        denied("001", job, "REAPPROVAL_REQUIRED");
        assertThat(count("teardown_approval")).isOne();

        when(time.now()).thenReturn(expired.plusSeconds(2));
        assertThat(approve.execute(b, job)).contains(job);
        approved(job, "B");
        verify(rental, times(4)).current("001");
        assertThat(handover.execute("001", 3).orElseThrow().rentalCheckedAt()).isEqualTo(expired.plusSeconds(2));
        assertThat(count("teardown_approval")).isEqualTo(2);
        assertThat(count(JOB + " AND status='WAITING'")).isOne();
        assertThat(count(REQUEST)).isOne();
    }

    private RentalHandoverCheck refreshAfterResponse(MvcResult result, RentalHandoverCheck.Status expected) {
        // MockMvc에서 서블릿 종료만 재현하고 실제 응답에 예약된 갱신을 기다린다.
        var request = result.getRequest();
        listener.requestDestroyed(new ServletRequestEvent(request.getServletContext(), request));
        return org.awaitility.Awaitility.await()
                .atMost(Duration.ofSeconds(6))
                .until(() -> handover.execute("001", 3).orElseThrow(), check -> check.status() == expected);
    }

    private EventEnvelope result(String job, String type, String status, String checked) {
        var payload = json.createObjectNode()
                .put("tenantId", "001")
                .put("jobId", job)
                .put("jobType", type)
                .put("result", status)
                .put("failureReason", status.equals("FAILED") ? "대조 필요" : null)
                .put("checkedAt", checked);
        return new EventEnvelope(UUID.randomUUID(), "EV-INF-01", 1, OffsetDateTime.parse(CHECKED), "001", payload);
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "FAILED"})
    @DisplayName("EV-INF-01·EV-TNT-08 현재 철거 완료·실패만 반영하고 중복·지연·재요청 경합에도 원 결과와 시각을 보존한다")
    void results(String status) throws Exception {
        var a = verified("A", 20);
        var job = observations.execute(a).orElseThrow();
        events.deploy(result("wrong", "TEARDOWN", status, CHECKED), "001");
        events.deploy(result(job, "DEPLOY", status, CHECKED), "001");
        events.deploy(result(job, "TEARDOWN", status, CHECKED), "002");
        assertThatThrownBy(() -> events.deploy(result(job, "TEARDOWN", status, "2027-01-15T02:10:00Z"), "001"))
                .isInstanceOf(UnreadableEventException.class);
        assertThat(count(JOB + " AND status='WAITING'")).isOne();
        when(time.now()).thenReturn(NOW.plusSeconds(1800));
        var first = result(job, "TEARDOWN", status, CHECKED);
        race(() -> events.deploy(first, "001"), resend::execute);
        int requests = count(RESEND);
        assertThat(requests).isBetween(0, 1);
        events.deploy(first, "001");
        events.deploy(
                result(job, "TEARDOWN", status.equals("FAILED") ? "COMPLETED" : "FAILED", "2027-01-16T09:00:00+09:00"),
                "001");
        resend.execute();
        assertThat(count(RESEND)).isEqualTo(requests);
        assertThat(count("operation_history WHERE operation_type='JOB_RESULT'")).isOne();
        assertThat(value("SELECT status FROM " + JOB)).isEqualTo(status);
        assertThat(value("SELECT coalesce(failure_reason,'-') FROM " + JOB))
                .isEqualTo(status.equals("FAILED") ? "대조 필요" : "-");
        assertThat(jdbc.sql("SELECT checked_at FROM " + JOB)
                        .query(OffsetDateTime.class)
                        .single()
                        .toInstant())
                .isEqualTo(OffsetDateTime.parse(CHECKED).toInstant());
        evidence.execute(a.key(), new Invalidation(Reason.HISTORY_ACCESS_CHANGED, NOW));
        denied("001", job, "JOB_NOT_WAITING");
        denied("001", "wrong", "JOB_MISMATCH");
        var b = verified("B", 10);
        assertThat(observations.execute(b)).isEmpty();
        assertThat(approve.execute(b, job)).isEmpty();
        assertThat(count(REQUEST)).isOne();
    }

    @Test
    @DisplayName("EV-TNT-08 대기 경계와 두 Pod 중복·원본 정리·재전송에도 동일 번호와 본문을 유지한다")
    void recovery() throws Exception {
        var job = observations.execute(verified("A", 20)).orElseThrow();
        when(time.now()).thenReturn(NOW.plusSeconds(1799));
        resend.execute();
        assertThat(count(RESEND)).isZero();
        when(time.now()).thenReturn(NOW.plusSeconds(1800));
        race(resend::execute, resend::execute);
        String original = value("SELECT event_id::text||payload::text FROM " + RESEND);
        assertThat(
                        count(
                                RESEND
                                        + " AND topic='central.tenant.deployment-result-resend-requested' AND message_key='001' AND tenant_id='001'"))
                .isOne();
        var payload = json.readTree(value("SELECT payload::text FROM " + RESEND));
        assertThat(payload.propertyNames()).containsExactlyInAnyOrder("tenantId", "jobId", "jobType", "requestedAt");
        assertThat(payload.get("tenantId").stringValue()).isEqualTo("001");
        assertThat(payload.get("jobId").stringValue()).isEqualTo(job);
        assertThat(payload.get("jobType").stringValue()).isEqualTo("TEARDOWN");
        assertThat(payload.get("requestedAt").stringValue()).isEqualTo("2027-01-15T11:30:00+09:00");
        jdbc.sql("UPDATE outbox_event SET status='SENT',sent_at='2027-01-15 11:30+09' WHERE event_type='EV-TNT-08'")
                .update();
        assertThat(jdbc.sql("DELETE FROM " + RESEND).update()).isZero();
        when(time.now()).thenReturn(NOW.plusSeconds(3600));
        race(resend::execute, resend::execute);
        assertThat(value("SELECT event_id::text||payload::text FROM " + RESEND + " AND status='PENDING'"))
                .isEqualTo(original);
        assertThat(count(REQUEST)).isOne();
        assertThat(count(JOB)).isOne();
        assertThat(count("operation_history WHERE operation_type='JOB_RESULT'")).isZero();
    }
}
