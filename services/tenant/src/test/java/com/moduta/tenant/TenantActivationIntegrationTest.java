package com.moduta.tenant;

import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.contains;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.testsupport.*;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.tenant.application.tenant.*;
import com.moduta.tenant.infra.client.ReadinessClients.*;
import com.moduta.tenant.infra.event.consume.TenantLifecycleHandler;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-03·04·09 활성화·재개 요청, F-TNT-11·17 준비 전환과 배포, F-TNT-20 지역 대여 사본 저장 확인 */
@SpringBootTest(properties = {"spring.data.redis.connect-timeout=3s", "spring.data.redis.timeout=3s"})
@IntegrationTest
@AutoConfigureMockMvc
@Import(TenantStatusRefreshTestConfiguration.class)
class TenantActivationIntegrationTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RegisterTenant register;

    @Autowired
    TenantLifecycleHandler events;

    @Autowired
    RetryStatusDelivery retry;

    @Autowired
    GetTenantStatus statusQuery;

    @Autowired
    JsonMapper json;

    @MockitoBean
    Drivers drivers;

    @MockitoBean
    Policy policy;

    @MockitoBean
    Station station;

    @MockitoBean
    Integration integration;

    private static final String ADMIN = "/admin/tenant/activation-requests";
    private static final String CENTRAL = "/central/tenant/activation-requests";
    private static final String HOME = "/admin/tenant/tenants/001/";
    private static final String WHEN = "2026-12-28T04:00:00+09:00";
    private static final String TOPIC = "001.rental.tenant-status-saved";
    private static final String BODY = "{\"reason\":\"준비 완료\"}";
    private static final String VERSION_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632011";
    private static final String VERSION_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632012";

    @MockitoBean
    com.moduta.tenant.infra.client.MasterClient master;

    String job;

    private String create(String name, String code) {
        var bounds = new TenantRegistration.Bounds(
                BigDecimal.valueOf(35), BigDecimal.valueOf(125), BigDecimal.valueOf(36), BigDecimal.valueOf(126));
        return register.execute(
                        new TenantRegistration.Form(
                                name, code, bounds, "DOC", LocalDate.of(2026, 12, 23), List.of(), null, null),
                        "central")
                .deploymentJobId();
    }

    @BeforeEach
    void setup() {
        job = create("시험시", "0123456789");
        when(station.counts("001")).thenReturn(reply(Map.of("operatingStationCount", 2, "availableStationCount", 1)));
        when(drivers.count("001"))
                .thenReturn(reply(Map.of("tenantId", "001", "activeDriverCount", 2, "countedAt", WHEN)));
        policy(1, 1, VERSION_1);
        migration("READY", "ALL_VERIFIED");
    }

    ApiResponse<JsonNode> reply(Map<String, ?> values) {
        return ApiResponse.of(json.valueToTree(values));
    }

    void policy(int count, int revision, String version) {
        when(policy.current("001")).thenReturn(policyReply(count, revision, version));
    }

    private ApiResponse<JsonNode> policyReply(int count, int revision, String version) {
        return reply(Map.of(
                "tenantId",
                "001",
                "hasCurrentPolicy",
                true,
                "currentVersionId",
                "0193d4e7-1da0-7fa4-a501-f4c7b1632013",
                "sellingProductCount",
                count,
                "importStatus",
                "CONFIRMED",
                "sourceRevision",
                revision,
                "confirmedVersionId",
                version,
                "checkedAt",
                WHEN));
    }

    void migration(String status, String reason) {
        when(integration.current("001")).thenReturn(reply(Map.of("status", status, "reason", reason)));
    }

    EventEnvelope event(String type, String id, Map<String, ?> values) {
        return new EventEnvelope(UUID.randomUUID(), type, 1, OffsetDateTime.parse(WHEN), id, json.valueToTree(values));
    }

    EventEnvelope deployment(String id, String jobId, boolean ok) {
        Map<String, Object> values = new HashMap<>(Map.of(
                "tenantId",
                id,
                "jobId",
                jobId,
                "jobType",
                "DEPLOY",
                "checkedAt",
                WHEN,
                "result",
                ok ? "COMPLETED" : "FAILED"));
        values.put("failureReason", ok ? null : "장애");
        return event("EV-INF-01", id, values);
    }

    EventEnvelope password(String id) {
        return event("EV-ACC-07", id, Map.of("tenantId", id, "changedAt", WHEN, "accountId", "local"));
    }

    void ready() {
        events.password(password("001"), "001");
        events.deploy(deployment("001", job, true), "001");
    }

    int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    String value(String sql) {
        return jdbc.sql(sql).query(String.class).single();
    }

    TrustedRequests local() {
        return fromGateway().user(TENANT_MASTER, "local").userTenant(new TenantId("001"));
    }

    TrustedRequests central() {
        return fromGateway().user(CENTRAL_MASTER, "central");
    }

    ResultActions submit(String key) throws Exception {
        return mvc.perform(post(HOME + "activation-requests")
                .with(local())
                .header("Idempotency-Key", key)
                .contentType("application/json")
                .content(BODY));
    }

    String submitted() throws Exception {
        submit("one").andExpect(status().isCreated());
        return value("SELECT request_id FROM activation_request WHERE status='PENDING'");
    }

    ResultActions accept(String request) throws Exception {
        return mvc.perform(post(CENTRAL + "/" + request + "/acceptances").with(central()));
    }

    ResultActions cancel(String request) throws Exception {
        return mvc.perform(post(ADMIN + "/" + request + "/cancellations").with(local()));
    }

    <T> List<T> race(Callable<T> a, Callable<T> b) throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CyclicBarrier(2);
            var first = pool.submit(() -> {
                start.await();
                return a.call();
            });
            var second = pool.submit(() -> {
                start.await();
                return b.call();
            });
            return Arrays.asList(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-TNT-11 E1·E2, F-TNT-17 E1·E4 배포와 최초 변경 순서가 달라도 준비 적용은 한 번, 발급 안내는 미발급일 때만")
    void eitherOrder(boolean early) {
        var change = password("001");
        if (early) {
            events.password(change, "001");
            events.password(password("001"), "001");
            assertThat(count("pending_preparation")).isOne();
        }
        var result = deployment("001", job, true);
        events.deploy(result, "001");
        events.deploy(result, "001");
        events.deploy(deployment("001", job, true), "001");
        if (!early) {
            assertThat(value("SELECT deployment_status FROM tenant")).isEqualTo("COMPLETED");
            assertThat(count("infrastructure_job WHERE issuance_notice_at IS NOT NULL"))
                    .isOne();
            jdbc.sql("UPDATE tenant SET master_issuance_status='UNKNOWN'").update();
        }
        events.password(change, "001");
        events.password(password("001"), "001");
        assertThat(value("SELECT operation_status||master_issuance_status FROM tenant"))
                .isEqualTo("READYISSUED");
        assertThat(count("pending_preparation")).isZero();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-05'")).isEqualTo(early ? 0 : 1);
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-TNT-02' AND payload->>'changeType'='APPLY' AND payload->>'operationStatus'='READY'"))
                .isOne();
        assertThat(count("status_delivery_ack WHERE change_no=2")).isOne();
    }

    @Test
    @DisplayName("F-TNT-11 E3 없는 지자체 최초 변경은 경보만 남기고 F-TNT-17 E2 종료 뒤에는 발급하지 않는다")
    void unknownAndEnded() {
        var unknown = password("002");
        events.password(unknown, "002");
        events.password(unknown, "002");
        assertThat(count("outbox_event WHERE event_type='EV-COM-01'")).isOne();
        events.password(password("001"), "001");
        jdbc.sql(
                        "UPDATE tenant SET operation_status='ENDED',status_reason='종료',status_actor_role='CENTRAL_MASTER',termination_type='CANCEL_REGISTRATION',ended_at=now(),cleanup_completed_at=now()")
                .update();
        events.deploy(deployment("001", job, true), "001");
        assertThat(count("outbox_event WHERE event_type IN ('EV-TNT-05','EV-TNT-02')"))
                .isZero();
        assertThat(count("pending_preparation")).isZero();
    }

    @Test
    @DisplayName("F-TNT-17 E3 인프라 배포 결과·해소 통지와 Tenant 재시도 토픽을 각각 구독한다")
    void deploymentSubscriptions(@Autowired org.springframework.kafka.config.KafkaListenerEndpointRegistry listeners) {
        var topics = listeners.getAllListenerContainers().stream()
                .map(container -> container.getContainerProperties().getTopics())
                .flatMap(Arrays::stream)
                .toList();
        for (String topic : List.of("central.infra.deployment-result", "central.infra.deployment-recovered")) {
            assertThat(topics).contains(topic).anyMatch(name -> name.startsWith(topic + ".tenant-central.retry"));
        }
    }

    private static final String RECOVERED_AT = "2026-12-28T03:59:45.123456+09:00";

    EventEnvelope recovery(String id, String jobId) {
        return event("EV-INF-02", id, Map.of("tenantId", id, "jobId", jobId, "recoveredAt", RECOVERED_AT));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "invalid"})
    @DisplayName("F-TNT-17 E3 해소 시각이 누락되거나 잘못되면 봉투 시각으로 재배포하지 않는다")
    void invalidRecoveryTime(String recoveredAt) {
        events.deploy(deployment("001", job, false), "001");
        var payload = new HashMap<>(Map.of("tenantId", "001", "jobId", job));
        if (recoveredAt != null) payload.put("recoveredAt", recoveredAt);
        var invalid = event("EV-INF-02", "001", payload);
        assertThatThrownBy(() -> events.recovered(invalid, "001"))
                .isInstanceOf(com.moduta.common.event.consume.UnreadableEventException.class)
                .hasMessageContaining("recoveredAt");
        assertThat(count("infrastructure_job WHERE status='FAILED' AND recovery_notified_at IS NULL"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-06'")).isOne();
    }

    @Test
    @DisplayName("F-TNT-17 E3 해소 통지가 먼저 오면 최초 시각만 보관하고 실패가 확정될 때 한 번만 요청한다")
    void recoveryBeforeFailure() {
        var first = recovery("001", job);
        events.recovered(first, "001");
        events.recovered(first, "001");
        events.recovered(
                new EventEnvelope(
                        UUID.randomUUID(),
                        first.eventType(),
                        1,
                        first.occurredAt().plusMinutes(2),
                        "001",
                        json.valueToTree(Map.of("tenantId", "001", "jobId", job, "recoveredAt", WHEN))),
                "001");
        assertThat(jdbc.sql("SELECT recovery_notified_at FROM infrastructure_job")
                        .query(OffsetDateTime.class)
                        .single()
                        .toInstant())
                .isEqualTo(Instant.parse(RECOVERED_AT));
        assertThat(value("SELECT deployment_status FROM tenant")).isEqualTo("WAITING");
        assertThat(count("infrastructure_job")).isOne();
        events.deploy(deployment("001", job, false), "001");
        events.recovered(recovery("001", job), "001");
        events.deploy(deployment("001", job, false), "001");
        assertThat(
                        count(
                                "infrastructure_job WHERE status='FAILED' AND recovery_notified_at IS NOT NULL AND failure_reason='장애'"))
                .isOne();
        assertThat(count("infrastructure_job WHERE status='WAITING' AND recovery_notified_at IS NULL"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-06'")).isEqualTo(2);
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-TNT-06' AND payload->>'jobId'=(SELECT current_deployment_job_id FROM tenant)"))
                .isOne();
    }

    @Test
    @DisplayName("F-TNT-17 E3 해소와 실패가 동시에 도착해도 같은 실패 건을 한 번만 교체한다")
    void recoveryAndFailureRace() throws Exception {
        race(
                () -> {
                    events.recovered(recovery("001", job), "001");
                    return null;
                },
                () -> {
                    events.deploy(deployment("001", job, false), "001");
                    return null;
                });
        assertThat(count("infrastructure_job")).isEqualTo(2);
        assertThat(count("outbox_event WHERE event_type='EV-TNT-06'")).isEqualTo(2);
        assertThat(value("SELECT current_deployment_job_id FROM tenant")).isNotEqualTo(job);
    }

    @Test
    @DisplayName("F-TNT-17 E1·E3 키·본문·작업 종류가 다르거나 작업 번호가 잘못된 해소 통지로 재배포하지 않는다")
    void recoveryScope() {
        events.deploy(
                event(
                        "EV-INF-01",
                        "001",
                        Map.of(
                                "tenantId",
                                "001",
                                "jobId",
                                job,
                                "jobType",
                                "TEARDOWN",
                                "result",
                                "FAILED",
                                "checkedAt",
                                WHEN,
                                "failureReason",
                                "장애")),
                "001");
        assertThat(value("SELECT deployment_status FROM tenant")).isEqualTo("WAITING");
        events.recovered(recovery("001", job), "002");
        events.recovered(event("EV-INF-02", "001", Map.of("tenantId", "002", "jobId", job)), "001");
        events.recovered(
                event("EV-INF-02", "001", Map.of("tenantId", "001", "jobId", job, "jobType", "TEARDOWN")), "001");
        assertThatThrownBy(() -> events.recovered(recovery("001", " "), "001"))
                .isInstanceOf(com.moduta.common.event.consume.UnreadableEventException.class);
        events.deploy(deployment("001", job, false), "001");
        assertThat(count("infrastructure_job WHERE recovery_notified_at IS NOT NULL"))
                .isZero();
        assertThat(count("infrastructure_job")).isOne();
    }

    @Test
    @DisplayName("F-TNT-17 E2·E3 실패 후 등록 취소된 현재 작업에는 뒤늦은 해소 통지 이력만 남긴다")
    void recoveryAfterCancellation() {
        events.deploy(deployment("001", job, false), "001");
        jdbc.sql(
                        "UPDATE tenant SET operation_status='ENDED',status_reason='종료',status_actor_role='CENTRAL_MASTER',termination_type='CANCEL_REGISTRATION',ended_at=now(),cleanup_completed_at=now()")
                .update();
        events.recovered(recovery("001", job), "001");
        assertThat(count("infrastructure_job WHERE status='FAILED' AND recovery_notified_at IS NOT NULL"))
                .isOne();
        assertThat(count("infrastructure_job")).isOne();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-06'")).isOne();
    }

    @Test
    @DisplayName("F-TNT-17 E1 해소 통지 전후에 성공이 확인되면 완료를 유지한다")
    void recoveryWithCompletion() {
        events.recovered(recovery("001", job), "001");
        events.deploy(deployment("001", job, true), "001");
        events.recovered(recovery("001", job), "001");
        assertThat(value("SELECT deployment_status FROM tenant")).isEqualTo("COMPLETED");
        assertThat(count("infrastructure_job")).isOne();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-05'")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"STOP", "CANCEL", "TEARDOWN", "DUE"})
    @DisplayName("F-TNT-17 E2·E3 해소 확인 후 중단·등록 취소·철거·종료 시각 도래가 먼저 기록되면 재배포하지 않는다")
    void blockedRecovery(String kind) {
        events.recovered(recovery("001", job), "001");
        jdbc.sql(
                        switch (kind) {
                            case "STOP" -> "UPDATE infrastructure_job SET cancel_requested_at=now()";
                            case "CANCEL" ->
                                "UPDATE tenant SET operation_status='ENDED',status_reason='종료',status_actor_role='CENTRAL_MASTER',termination_type='CANCEL_REGISTRATION',ended_at=now(),cleanup_completed_at=now()";
                            case "TEARDOWN" ->
                                "INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at) VALUES('remove','001','TEARDOWN','WAITING',now())";
                            default ->
                                "INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason) VALUES('001',2,'ENDED','RESERVED',now()-interval '1 second','central','종료')";
                        })
                .update();
        events.deploy(deployment("001", job, false), "001");
        assertThat(count("infrastructure_job WHERE job_type='DEPLOY'")).isOne();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-06'")).isOne();
    }

    @Test
    @DisplayName("F-TNT-17 E1·E3 실패 해소 동시 통지는 한 번만 재배포하고 이전 작업과 다른 관할의 결과를 무시한다")
    void retryJob() throws Exception {
        events.deploy(deployment("001", job, false), "001");
        events.deploy(deployment("001", job, false), "001");
        events.recovered(recovery("002", job), "002");
        events.recovered(recovery("001", "older"), "001");
        assertThat(count("infrastructure_job")).isOne();
        Callable<Void> action = () -> {
            events.recovered(recovery("001", job), "001");
            return null;
        };
        race(action, action);
        String next = value("SELECT current_deployment_job_id FROM tenant");
        assertThat(next).isNotEqualTo(job);
        assertThat(count("infrastructure_job")).isEqualTo(2);
        assertThat(count("outbox_event WHERE event_type='EV-TNT-06'")).isEqualTo(2);
        events.deploy(deployment("001", job, true), "001");
        events.deploy(deployment("002", next, true), "002");
        assertThat(value("SELECT deployment_status FROM tenant")).isEqualTo("WAITING");
        events.deploy(deployment("001", next, true), "001");
        events.deploy(deployment("001", next, true), "001");
        assertThat(count("outbox_event WHERE event_type='EV-TNT-05'")).isOne();
        assertThat(value("SELECT failure_reason FROM infrastructure_job WHERE status='FAILED'"))
                .isEqualTo("장애");
    }

    private ResultActions checkPolicy(String operation, String product, boolean passed) throws Exception {
        return mvc.perform(post(HOME + "readiness-checks").with(local()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestType").value("ACTIVATE"))
                .andExpect(jsonPath("$.data.items[?(@.itemCode == 'OPERATION_POLICY')].result")
                        .value(contains(operation)))
                .andExpect(jsonPath("$.data.items[?(@.itemCode == 'PASS_PRODUCT')].result")
                        .value(contains(product)))
                .andExpect(jsonPath("$.data.isPassed").value(passed));
    }

    @Test
    @DisplayName("F-TNT-03 A1 Policy가 5초 동안 응답하지 않으면 운영 정책과 이용권 상품 모두 확인 불가다")
    void policyTimeout() throws Exception {
        ready();
        var release = new CountDownLatch(1);
        var valid = policyReply(1, 1, VERSION_1);
        when(policy.current("001")).thenAnswer(call -> {
            // 점검이 응답을 끝까지 기다리면 정상 자료가 도착해 잘못 통과한다.
            release.await(8, TimeUnit.SECONDS);
            return valid;
        });
        long start = System.nanoTime();
        try {
            checkPolicy("UNKNOWN", "UNKNOWN", false);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofSeconds(5));
        } finally {
            release.countDown();
        }
    }

    @ParameterizedTest
    @CsvSource({"404, POL_TENANT_NOT_FOUND", "503, POL_SNAPSHOT_UNAVAILABLE"})
    @DisplayName("F-TNT-03 A1 API-POL-17의 404·503은 운영 정책과 이용권 상품 모두 확인 불가다")
    void policyLookupFailure(int status, String code) throws Exception {
        ready();
        when(policy.current("001")).thenThrow(RemoteCallException.error("policy", status, code));
        checkPolicy("UNKNOWN", "UNKNOWN", false);
    }

    @ParameterizedTest
    @CsvSource({"READY, ALL_VERIFIED, NOT_MET", "UNKNOWN, TARGET_UNKNOWN, UNKNOWN"})
    @DisplayName("F-TNT-03 A1 시행 정책이 없으면 미충족이지만 최초 활성화 전환 대상이 불명이면 확인 불가다")
    void noCurrentPolicy(String status, String reason, String expected) throws Exception {
        ready();
        migration(status, reason);
        var absent = json.createObjectNode()
                .put("tenantId", "001")
                .put("hasCurrentPolicy", false)
                .putNull("currentVersionId")
                .put("sellingProductCount", 0)
                .put("importStatus", "MISSING")
                .putNull("sourceRevision")
                .putNull("confirmedVersionId")
                .put("checkedAt", WHEN);
        when(policy.current("001")).thenReturn(ApiResponse.of(absent));
        checkPolicy(expected, "NOT_MET", false)
                .andExpect(jsonPath("$.data.isMigrationTarget").value(status.equals("READY") ? Boolean.TRUE : null));
    }

    @ParameterizedTest
    @CsvSource({"0, NOT_MET, false", "1, MET, true", "20, MET, true", "21, NOT_MET, false"})
    @DisplayName("F-TNT-03 A1·D-TNT-09 나머지 조건이 충족되면 판매 상품이 1~20개일 때만 통과한다")
    void sellingProductBoundaries(int count, String expected, boolean passed) throws Exception {
        ready();
        policy(count, 1, VERSION_1);
        checkPolicy("MET", expected, passed);
    }

    @Test
    @DisplayName("F-TNT-03 A1·E1~3, F-TNT-04 E2, F-TNT-09 사전 등록만 마치면 제출하되 이관과 최신 정책을 다시 확인한 뒤 수락한다")
    void twoLevels() throws Exception {
        submit("one")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TNT_STATUS_NOT_ALLOWED"));
        ready();
        migration("CHECKING", "REGISTERING");
        mvc.perform(post(HOME + "readiness-checks").with(local()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isPassed").value(false));
        submit("one")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("NOT_PASSED"));
        assertThat(count("activation_request")).isZero();
        migration("CHECKING", "ROSTER_ONLY");
        String request = submitted();
        submit("one")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.requestId").value(request))
                .andExpect(jsonPath("$.data.check.items[5].reasonCode").value("ROSTER_ONLY"));
        submit("two")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TNT_PENDING_REQUEST_EXISTS"));
        mvc.perform(post(HOME + "activation-requests")
                        .with(local())
                        .header("Idempotency-Key", "one")
                        .contentType("application/json")
                        .content(BODY.replace("완료", "수정")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TNT_IDEMPOTENCY_KEY_CONFLICT"));
        mvc.perform(get(ADMIN + "/" + request).with(local()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.submittedCheck.migrationCheck").value("PASS"))
                .andExpect(jsonPath("$.data.submittedCheck.migrationReason").value("ROSTER_ONLY"))
                .andExpect(jsonPath("$.data.currentCheck.isPassed").value(false));
        accept(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.check.items[5].result").value("NOT_MET"));
        migration("READY", "ALL_VERIFIED");
        policy(1, 1, VERSION_2);
        accept(request).andExpect(jsonPath("$.data.check.items[0].reasonCode").value("IMPORT_UNKNOWN"));
        policy(1, 2, "not-a-version");
        accept(request).andExpect(jsonPath("$.data.check.items[0].reasonCode").value("IMPORT_UNKNOWN"));
        policy(1, 2, VERSION_2);
        mvc.perform(get(CENTRAL + "/" + request).with(central()))
                .andExpect(jsonPath("$.data.currentCheck.isPassed").value(true));
        when(drivers.count("001")).thenThrow(new RuntimeException("응답 없음"));
        accept(request)
                .andExpect(jsonPath("$.data.check.items[4].result").value("UNKNOWN"))
                .andExpect(jsonPath("$.data.result").value("NOT_PASSED"));
        assertThat(count("outbox_event WHERE event_type='EV-TNT-04'")).isOne();
        doReturn(reply(Map.of("tenantId", "001", "activeDriverCount", 1, "countedAt", WHEN)))
                .when(drivers)
                .count("001");
        mvc.perform(post(CENTRAL + "/" + request + "/acceptances")
                        .with(central())
                        .contentType("application/json")
                        .content("{\"documentNo\":\"DOC\",\"receivedOn\":\"2026-12-28\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.appliedAt").value(org.hamcrest.Matchers.endsWith("+09:00")))
                .andExpect(jsonPath("$.data.appliedNo").value(3));
        mvc.perform(get(CENTRAL + "/" + request).with(central()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.acceptanceDocument.documentNo").value("DOC"))
                .andExpect(
                        jsonPath("$.data.submittedCheck.policySourceRevision").value(1))
                .andExpect(jsonPath("$.data.acceptedCheck.policySourceRevision").value(2))
                .andExpect(jsonPath("$.data.currentCheck").doesNotExist());
        assertThat(count("outbox_event WHERE event_type='EV-TNT-04'")).isEqualTo(2);
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-TNT-02' AND payload->>'operationStatus'='ACTIVE' AND payload#>>'{flags,isRentalAllowed}'='true'"))
                .isOne();
        assertThat(count("status_history WHERE operation_status='ACTIVE'")).isOne();
        assertThat(count("status_delivery_ack")).isEqualTo(2);
        accept(request).andExpect(status().isConflict());
        cancel(request).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("F-TNT-03·04 전환 대상 없음과 재개, 최초 개시 시각 유지 및 공통 다섯 항목 재점검")
    void resume() throws Exception {
        ready();
        migration("NOT_APPLICABLE", "NO_LEGACY_SERVICE");
        String first = submitted();
        accept(first)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.check.isMigrationTarget").value(false));
        var started = statusQuery.execute("001", null).getFirstActivatedAt();
        assertThat(started).isNotNull();
        jdbc.sql(
                        "UPDATE tenant SET operation_status='PAUSED',status_reason='점검',status_actor_role='CENTRAL_MASTER',version=version+1")
                .update();
        clearInvocations(integration);
        policy(21, 2, VERSION_2);
        submit("resume").andExpect(jsonPath("$.data.check.items[1].reasonCode").value("PASS_COUNT_OUT_OF_RANGE"));
        policy(20, 2, VERSION_2);
        submit("resume")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.check.items.length()").value(5));
        String next = value("SELECT request_id FROM activation_request WHERE status='PENDING'");
        when(station.counts("001")).thenReturn(reply(Map.of("operatingStationCount", 1, "availableStationCount", 0)));
        accept(next).andExpect(jsonPath("$.data.check.items[3].reasonCode").value("NO_RENTABLE_STATION"));
        when(station.counts("001")).thenReturn(reply(Map.of("operatingStationCount", 1, "availableStationCount", 1)));
        accept(next).andExpect(jsonPath("$.data.result").value("ACCEPTED"));
        assertThat(statusQuery.execute("001", null).getFirstActivatedAt()).isEqualTo(started);
        assertThat(count("activation_request WHERE accepted_migration_check='SKIPPED'"))
                .isOne();
        verifyNoInteractions(integration);
    }

    @Test
    @DisplayName("F-TNT-03 A2·E4, F-TNT-04 A1·E1, F-TNT-09 E1 관할과 권한, 취소·반려, 목록과 커서")
    void authorization() throws Exception {
        ready();
        String request = submitted();
        var other = fromGateway().user(TENANT_MASTER, "other").userTenant(new TenantId("002"));
        var reader = fromGateway().user(TENANT_GENERAL, "reader").userTenant(new TenantId("001"));
        var viewer = fromGateway().user(CENTRAL_GENERAL, "viewer");
        mvc.perform(post(HOME + "readiness-checks").with(reader)).andExpect(status().isForbidden());
        mvc.perform(post(HOME + "readiness-checks").with(other)).andExpect(status().isForbidden());
        mvc.perform(post(CENTRAL + "/" + request + "/acceptances").with(viewer)).andExpect(status().isForbidden());
        mvc.perform(post(CENTRAL + "/" + request + "/rejections").with(local())).andExpect(status().isForbidden());
        mvc.perform(get(ADMIN + "/" + request).with(other)).andExpect(status().isForbidden());
        mvc.perform(post(ADMIN + "/" + request + "/cancellations").with(other)).andExpect(status().isForbidden());
        mvc.perform(get(ADMIN).with(other))
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get(CENTRAL).with(reader)).andExpect(status().isForbidden());
        mvc.perform(get(ADMIN + "/" + request).with(reader)).andExpect(status().isOk());
        mvc.perform(get(CENTRAL + "/" + request).with(viewer)).andExpect(status().isOk());
        cancel(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestStatus").value("CANCELLED"));
        cancel(request).andExpect(status().isConflict());
        submit("two").andExpect(status().isCreated());
        String pending = value("SELECT request_id FROM activation_request WHERE status='PENDING'");
        var list = mvc.perform(get(CENTRAL).param("size", "1").with(viewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].requestId").value(pending))
                .andReturn();
        String cursor = json.readTree(list.getResponse().getContentAsByteArray())
                .path("page")
                .path("nextCursor")
                .asString();
        mvc.perform(get(CENTRAL).param("cursor", cursor).with(viewer))
                .andExpect(jsonPath("$.data[0].requestId").value(request));
        mvc.perform(get(CENTRAL)
                        .param("cursor", cursor)
                        .param("status", "PENDING")
                        .with(viewer))
                .andExpect(status().isBadRequest());
        mvc.perform(get(ADMIN).param("size", "0").with(local())).andExpect(status().isBadRequest());
        mvc.perform(get(CENTRAL + "/bad").with(central())).andExpect(status().isBadRequest());
        mvc.perform(post(CENTRAL + "/" + pending + "/acceptances")
                        .with(central())
                        .contentType("application/json")
                        .content("{\"documentNo\":\"DOC\"}"))
                .andExpect(status().isBadRequest());
        clearInvocations(integration);
        mvc.perform(post(CENTRAL + "/" + pending + "/rejections")
                        .with(central())
                        .contentType("application/json")
                        .content("{\"rejectReason\":\"검토 필요\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestStatus").value("REJECTED"));
        mvc.perform(post(CENTRAL + "/" + pending + "/rejections").with(central()))
                .andExpect(status().isConflict());
        mvc.perform(get(ADMIN).with(reader).param("status", "REJECTED").param("requestType", "ACTIVATE"))
                .andExpect(jsonPath("$.data.length()").value(1));
        verifyNoInteractions(integration);
        assertThat(
                        count(
                                "outbox_event WHERE payload->>'alertType'='TNT_ACTIVATION_REJECTED' AND payload#>>'{params,rejectReason}'='검토 필요'"))
                .isOne();
        assertThat(value("SELECT operation_status FROM tenant")).isEqualTo("READY");
    }

    @Test
    @DisplayName("F-TNT-03 E2·E5, F-TNT-04 E3 동시 제출은 하나만 접수하고 점검 중 원본 변경이나 취소를 덮어쓰지 않는다")
    void competing() throws Exception {
        ready();
        var answer = reply(Map.of("operatingStationCount", 1, "availableStationCount", 1));
        when(station.counts("001"))
                .thenAnswer(call -> {
                    jdbc.sql("UPDATE tenant SET version=version+1 WHERE tenant_id='001'")
                            .update();
                    return answer;
                })
                .thenReturn(answer);
        submit("changed")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TNT_STATUS_CHANGED"));
        assertThat(race(
                        () -> submit("a").andReturn().getResponse().getStatus(),
                        () -> submit("b").andReturn().getResponse().getStatus()))
                .containsExactlyInAnyOrder(201, 409);
        String request = value("SELECT request_id FROM activation_request");
        var started = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        when(station.counts("001")).thenAnswer(call -> {
            started.countDown();
            if (!cancelled.await(4, TimeUnit.SECONDS)) throw new IllegalStateException();
            return answer;
        });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var result = pool.submit(() -> accept(request)
                    .andExpect(jsonPath("$.code").value("TNT_STATUS_CHANGED"))
                    .andReturn()
                    .getResponse()
                    .getStatus());
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            cancel(request).andExpect(status().isOk());
            cancelled.countDown();
            assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(409);
        }
        assertThat(count("status_history WHERE operation_status='ACTIVE'")).isZero();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-04'")).isOne();
    }

    private EventEnvelope saved(String id, long number) {
        return event("EV-RNT-13", id, Map.of("savedAt", WHEN, "savedChangeNo", number));
    }

    @Test
    @DisplayName("F-TNT-20 E1·E2 동일 이벤트 재전송, 최초 발행 기한, 동시 경보, 늦거나 다른 지역·번호인 회신")
    void delivery() throws Exception {
        ready();
        String request = submitted();
        accept(request).andExpect(status().isOk());
        String original = value(
                "SELECT event_id::text||payload::text FROM outbox_event WHERE event_type='EV-TNT-02' AND payload->>'changeNo'='2'");
        jdbc.sql("UPDATE outbox_event SET status='SENT',sent_at=now()-interval '2 min' WHERE event_type='EV-TNT-02'")
                .update();
        jdbc.sql("UPDATE status_delivery_ack SET next_attempt_at=now()-interval '1 second' WHERE change_no=2")
                .update();
        retry.execute();
        assertThat(
                        count(
                                "status_delivery_ack WHERE change_no=2 AND attempt_count=1 AND first_sent_at IS NOT NULL AND alerted_at IS NULL"))
                .isOne();
        assertThat(
                        value(
                                "SELECT event_id::text||payload::text FROM outbox_event WHERE event_type='EV-TNT-02' AND status='PENDING'"))
                .isEqualTo(original);
        jdbc.sql(
                        "UPDATE status_delivery_ack SET next_attempt_at=now(),first_sent_at=now()-interval '5 minutes' WHERE change_no=2")
                .update();
        jdbc.sql("UPDATE outbox_event SET status='SENT',sent_at=now() WHERE event_type='EV-TNT-02'")
                .update();
        Callable<Void> action = () -> {
            retry.execute();
            return null;
        };
        race(action, action);
        assertThat(count("status_delivery_ack WHERE change_no=2 AND attempt_count=2 AND alerted_at IS NOT NULL"))
                .isOne();
        jdbc.sql("UPDATE status_delivery_ack SET next_attempt_at=now() WHERE change_no=2")
                .update();
        jdbc.sql("UPDATE outbox_event SET status='SENT',sent_at=now() WHERE event_type='EV-TNT-02'")
                .update();
        retry.execute();
        assertThat(count("status_delivery_ack WHERE change_no=2 AND attempt_count=3"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-COM-01' AND message_key='001:2'"))
                .isOne();
        events.saved(saved("002", 2), "002.rental.tenant-status-saved", "002");
        events.saved(saved("001", 2), "002.rental.tenant-status-saved", "001");
        events.saved(saved("001", 2), TOPIC, "002");
        events.saved(saved("001", 1), TOPIC, "001");
        assertThat(count("status_delivery_ack WHERE ack_at IS NOT NULL")).isZero();
        var ack = saved("001", 2);
        events.saved(ack, TOPIC, "001");
        var received = value("SELECT ack_at::text FROM status_delivery_ack WHERE change_no=2");
        events.saved(ack, TOPIC, "001");
        events.saved(saved("001", 2), TOPIC, "001");
        assertThat(value("SELECT ack_at::text FROM status_delivery_ack WHERE change_no=2"))
                .isEqualTo(received);
        assertThat(count("status_delivery_ack WHERE change_no=3 AND ack_at IS NULL"))
                .isOne();
        assertThat(count("status_delivery_ack WHERE change_no=2 AND next_attempt_at IS NULL"))
                .isOne();
    }

    @Test
    @DisplayName("F-TNT-20 E2 자동 복구 불가 확정은 즉시 경보하고 아직 보내는 중이면 기한을 시작하지 않는다")
    void failed() {
        ready();
        jdbc.sql("UPDATE status_delivery_ack SET next_attempt_at=now(),created_at=now()-interval '10 minutes'")
                .update();
        retry.execute();
        assertThat(count("outbox_event WHERE event_type='EV-COM-01'")).isZero();
        jdbc.sql("UPDATE outbox_event SET status='FAILED' WHERE event_type='EV-TNT-02'")
                .update();
        retry.execute();
        jdbc.sql("UPDATE status_delivery_ack SET next_attempt_at=now()").update();
        retry.execute();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-02' AND status='FAILED'"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-COM-01'")).isOne();
    }

    @Test
    @DisplayName("F-TNT-17 E4 발급 안내가 발송 실패해도 배포는 완료 상태이고 중앙 MASTER가 직접 발급한다")
    void issuanceWithoutNotice() throws Exception {
        events.deploy(deployment("001", job, true), "001");
        assertThat(jdbc.sql("UPDATE outbox_event SET status='FAILED' WHERE event_type='EV-TNT-05'")
                        .update())
                .isOne();
        events.deploy(deployment("001", job, true), "001");
        when(master.issue(any()))
                .thenReturn(ApiResponse.of(new com.moduta.tenant.infra.client.MasterClient.Result(
                        "ALREADY_EXISTS", "local", "local-master", null, null)));
        mvc.perform(post("/central/tenant/tenants/001/master-issuances")
                        .with(central())
                        .contentType("application/json")
                        .content("{\"expectedVersion\":2,\"managerName\":\"담당자\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.masterIssuanceStatus").value("ISSUED"));
        assertThat(count("outbox_event WHERE event_type='EV-TNT-05' AND status='FAILED'"))
                .isOne();
    }

    @Test
    @DisplayName("F-TNT-20 E2 기한을 넘기고 다음 점검 직전에 받은 회신도 한 번 경보한 뒤 재전송을 끝낸다")
    void lateReceipt() throws Exception {
        ready();
        jdbc.sql(
                        "UPDATE outbox_event SET status='SENT',sent_at=now()-interval '301 seconds' WHERE event_type='EV-TNT-02'")
                .update();
        events.saved(saved("001", 2), TOPIC, "001");
        events.saved(saved("001", 2), TOPIC, "001");
        retry.execute();
        assertThat(
                        count(
                                "status_delivery_ack WHERE ack_at IS NOT NULL AND alerted_at IS NOT NULL AND next_attempt_at IS NULL"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-COM-01'")).isOne();
    }

    @Test
    @DisplayName("F-TNT-20 E2 회신 행 잠금 대기 중 경보 기한이 지나면 경보하고 확인을 종료한다")
    void blockedReceipt() throws Exception {
        ready();
        try (var worker = Executors.newSingleThreadExecutor()) {
            var pending = transaction.execute(status -> {
                jdbc.sql("SELECT change_no FROM status_delivery_ack WHERE tenant_id='001' AND change_no=2 FOR UPDATE")
                        .query(Long.class)
                        .single();
                var receipt = worker.submit(() -> events.saved(saved("001", 2), TOPIC, "001"));
                org.awaitility.Awaitility.await()
                        .pollInSameThread()
                        .atMost(10, TimeUnit.SECONDS)
                        .until(() -> jdbc.sql("""
                                SELECT EXISTS (SELECT FROM pg_locks
                                  WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                                """).query(Boolean.class).single());
                // 잠금 대기 시작과 해제 사이에 기한이 오도록 최초 발행 시각을 맞춘다.
                jdbc.sql("""
                        UPDATE status_delivery_ack SET first_sent_at=clock_timestamp()-interval '5 minutes'
                        WHERE tenant_id='001' AND change_no=2
                        """).update();
                return receipt;
            });
            Objects.requireNonNull(pending).get(15, TimeUnit.SECONDS);
        }
        assertThat(count("status_delivery_ack WHERE ack_at=alerted_at AND ack_at>=first_sent_at+interval '5 minutes'"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-COM-01'")).isOne();
    }

    @Test
    @DisplayName("F-TNT-20 E2 첫 점검 전 운영 재전송에도 최초 성공 시각을 기준으로 한 번만 경보한다")
    void resendBeforeReceipt(@Autowired com.moduta.common.event.outbox.Outbox outbox) {
        ready();
        jdbc.sql("UPDATE outbox_event SET status='SENT',sent_at=now()-interval '6 min' WHERE event_type='EV-TNT-02'")
                .update();
        var event = UUID.fromString(value("SELECT event_id::text FROM status_delivery_ack"));
        String first = value("SELECT sent_at::text FROM outbox_event WHERE event_type='EV-TNT-02'");
        transaction.executeWithoutResult(
                status -> assertThat(outbox.resend(event)).isTrue());
        assertThat(value("SELECT first_sent_at::text FROM status_delivery_ack")).isEqualTo(first);
        jdbc.sql("UPDATE outbox_event SET status='SENT',sent_at=now() WHERE event_type='EV-TNT-02'")
                .update();
        retry.execute();
        events.saved(saved("001", 2), TOPIC, "001");
        assertThat(value("SELECT first_sent_at::text FROM status_delivery_ack")).isEqualTo(first);
        assertThat(count("outbox_event WHERE event_type='EV-COM-01'")).isOne();
    }

    @Test
    @DisplayName("F-TNT-20 보관 기한이 지나도 미회신 원본만 남기고 회신 후에는 정리한다")
    void retainUntilReceipt() {
        ready();
        jdbc.sql("UPDATE outbox_event SET status='SENT',sent_at=now()-interval '8 days'")
                .update();
        String clean = "DELETE FROM outbox_event WHERE status='SENT' AND sent_at<now()-interval '7 days'";
        jdbc.sql(clean).update();
        assertThat(count("outbox_event")).isOne();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-02'")).isOne();
        events.saved(saved("001", 2), TOPIC, "001");
        assertThat(jdbc.sql(clean).update()).isOne();
    }

    private void track(long change, String action, long reservation) {
        jdbc.sql("""
            INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,reservation_no,change_no,document_no,received_on)
            VALUES ('001',?,'CENTRAL_MASTER','central',?,?,'DOC',current_date)
            """).params(action, reservation, change).update();
        var event = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO outbox_event(event_id,event_type,schema_version,topic,message_key,tenant_id,payload,occurred_at,status,attempt_count,sent_at)
            VALUES (?,'EV-TNT-02',1,'central.tenant.status-changed','001','001',jsonb_build_object('changeNo',?::bigint),now(),'SENT',1,now())
            """).params(event, change).update();
        jdbc.sql("""
            INSERT INTO status_delivery_ack(tenant_id,change_no,event_id,next_attempt_at)
            VALUES ('001',?,?,now()+interval '1 minute')
            """).params(change, event).update();
        jdbc.sql("UPDATE tenant SET latest_status_change_no=?,version=version+1 WHERE tenant_id='001'")
                .param(change)
                .update();
    }

    @Autowired
    org.springframework.transaction.support.TransactionTemplate transaction;

    @Test
    @DisplayName("F-TNT-04·20 남은 종료 예정을 수락 이벤트에 보존하고 적용 직후에도 그 예정의 경보 기한을 유지한다")
    void appliedDeadline() throws Exception {
        ready();
        jdbc.sql("""
            INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason)
            VALUES ('001',3,'ENDED','RESERVED',now()+interval '1 hour','central','test')
            """).update();
        track(3, "SCHEDULE", 3);
        String request = submitted();
        accept(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedNo").value(4));
        assertThat(
                        count(
                                "outbox_event WHERE payload#>>'{reservation,reservationNo}'='3' AND payload->>'previousAppliedNo'='2'"))
                .isOne();
        jdbc.sql("UPDATE status_reservation SET effective_at=now()-interval '1 second' WHERE tenant_id='001'")
                .update();
        transaction.executeWithoutResult(s -> {
            jdbc.sql(
                            "UPDATE status_reservation SET status='APPLIED',closed_change_no=5 WHERE tenant_id='001' AND reservation_no=3")
                    .update();
            long op = jdbc.sql("""
                INSERT INTO operation_history(tenant_id,operation_type,actor_role,reservation_no,change_no)
                VALUES ('001','APPLY','SYSTEM',3,5) RETURNING history_id
                """).query(Long.class).single();
            jdbc.sql("""
                INSERT INTO status_history(tenant_id,history_id,applied_no,previous_applied_no,operation_status,applied_at)
                VALUES ('001',?,5,4,'ENDED',now())
                """).param(op).update();
            jdbc.sql("""
                UPDATE tenant SET operation_status='ENDED',ended_at=now(),termination_type='NORMAL',status_actor_role='CENTRAL_MASTER',
                status_reason='종료',latest_status_change_no=5,applied_status_change_no=5 WHERE tenant_id='001'
                """).update();
        });
        retry.execute();
        assertThat(count("outbox_event WHERE event_type='EV-COM-01' AND message_key='001:3'"))
                .isOne();
    }

    @Test
    @DisplayName("F-TNT-20 E2 교체·취소된 예약은 이전 예정 시각 대신 최초 발행 5분 뒤 각각 경보한다")
    void closedDeadlines() {
        ready();
        jdbc.sql("""
            INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason,closed_change_no,previous_reservation_no)
            VALUES ('001',3,'ENDED','REPLACED',now()-interval '1 minute','central','test',4,null),
                   ('001',4,'ENDED','CANCELLED',now()-interval '1 second','central','test',5,3)
            """).update();
        track(3, "SCHEDULE", 3);
        track(4, "REPLACE", 4);
        track(5, "CANCEL", 4);
        retry.execute();
        assertThat(count("outbox_event WHERE event_type='EV-COM-01'")).isZero();
        jdbc.sql("UPDATE outbox_event SET sent_at=now()-interval '5 minutes' WHERE status='SENT'")
                .update();
        retry.execute();
        assertThat(count("outbox_event WHERE event_type='EV-COM-01'")).isEqualTo(3);
    }

    @Test
    @DisplayName("F-TNT-03 E3·04 E2 정책 미확정과 차수 역행, 조회 실패 및 잘못된 버전은 수락 근거로 쓸 수 없다")
    void invalidEvidence() throws Exception {
        ready();
        policy(1, 2, VERSION_2);
        String request = submitted();
        policy(1, 1, VERSION_1);
        accept(request).andExpect(jsonPath("$.data.check.items[0].reasonCode").value("IMPORT_UNKNOWN"));
        var pending = json.createObjectNode();
        pending.put("tenantId", "001")
                .put("hasCurrentPolicy", true)
                .put("currentVersionId", VERSION_2)
                .put("sellingProductCount", 1)
                .put("checkedAt", WHEN)
                .put("importStatus", "PENDING")
                .put("sourceRevision", 3)
                .putNull("confirmedVersionId");
        when(policy.current("001")).thenReturn(ApiResponse.of(pending));
        accept(request).andExpect(jsonPath("$.data.check.items[0].reasonCode").value("IMPORT_PENDING"));
        pending.put("currentVersionId", "bad");
        accept(request).andExpect(jsonPath("$.data.check.items[0].reasonCode").value("IMPORT_UNKNOWN"));
        when(integration.current("001")).thenReturn(null);
        accept(request).andExpect(jsonPath("$.data.check.items[5].result").value("UNKNOWN"));
        assertThat(count("activation_request WHERE status='PENDING' AND accepted_source_revision IS NULL"))
                .isOne();
    }
}
