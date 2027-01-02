package com.moduta.tenant;

import static com.moduta.common.core.user.UserRole.CENTRAL_MASTER;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.testsupport.*;
import com.moduta.tenant.application.tenant.*;
import com.moduta.tenant.infra.event.consume.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-TNT-19 운영 중지·종료 예정 적용. 등록 취소의 요청·회신과 F-TNT-17 배포 결과를 따로 대조한다. */
@SpringBootTest
@IntegrationTest
@Import(TenantStatusRefreshTestConfiguration.class)
class DeploymentCancellationIntegrationTest {
    private static final String REPLY = "central.infra.deployment-cancel-result";
    private static final String REQUEST = "central.tenant.deployment-cancel-requested";
    private static final String CHECKED = "2026-12-30T10:00:00.123456+09:00";
    private static final String LATER = "2026-12-30T10:01:00+09:00";

    @MockitoSpyBean
    Outbox outbox;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RegisterTenant register;

    @Autowired
    ManageEndReservation end;

    @Autowired
    ApplyStatusReservations apply;

    @Autowired
    RequestDeploymentCancellation retry;

    @Autowired
    DeploymentCancellationHandler handler;

    @Autowired
    TenantLifecycleHandler lifecycle;

    @Autowired
    JsonMapper json;

    @Autowired
    BusinessNumbers numbers;

    @MockitoBean
    KafkaTemplate<String, String> kafka;

    private String job;

    @BeforeEach
    void schedule() {
        var bounds = new TenantRegistration.Bounds(
                BigDecimal.valueOf(35), BigDecimal.valueOf(125), BigDecimal.valueOf(36), BigDecimal.valueOf(126));
        job = register.execute(
                        new TenantRegistration.Form(
                                "시험시", "0123456789", bounds, "DOC", LocalDate.of(2026, 12, 23), List.of(), null, null),
                        "central")
                .deploymentJobId();
        end.execute(new StatusReservations.Command(
                "001",
                "central",
                CENTRAL_MASTER,
                null,
                StatusReservations.Action.SCHEDULE,
                null,
                new StatusReservations.Form(1L, "등록 취소", null, "DOC", LocalDate.of(2026, 12, 24), "001")));
        jdbc.sql("UPDATE status_reservation SET effective_at=clock_timestamp()-interval '1 second'")
                .update();
    }

    private int count(String from) {
        return jdbc.sql("SELECT count(*) FROM " + from).query(Integer.class).single();
    }

    private UUID first() {
        return jdbc.sql("SELECT request_event_id FROM deployment_cancel_request")
                .query(UUID.class)
                .single();
    }

    private ObjectNode payload(UUID request, String result, String reason) {
        return json.createObjectNode()
                .put("tenantId", "001")
                .put("jobId", job)
                .put("requestEventId", request.toString())
                .put("result", result)
                .put("failureReason", reason)
                .put("checkedAt", CHECKED);
    }

    private EventEnvelope event(String type, ObjectNode p) {
        return new EventEnvelope(
                numbers.nextUuid(),
                type,
                1,
                OffsetDateTime.parse(LATER),
                p.path("tenantId").asString(),
                p);
    }

    private void reply(ObjectNode p) {
        handler.handle(event("EV-INF-03", p), "001");
    }

    private void deploy(boolean completed) {
        lifecycle.deploy(
                event(
                        "EV-INF-01",
                        json.createObjectNode()
                                .put("tenantId", "001")
                                .put("jobId", job)
                                .put("jobType", "DEPLOY")
                                .put("result", completed ? "COMPLETED" : "FAILED")
                                .put("failureReason", completed ? null : "배포 실패")
                                .put("checkedAt", LATER)),
                "001");
    }

    private void outcome(UUID request, String result, String reason, String checked) {
        assertThat(jdbc.sql("""
            SELECT count(*) FROM deployment_cancel_request
            WHERE request_event_id=? AND result=? AND failure_reason IS NOT DISTINCT FROM ?
              AND checked_at=?::timestamptz
            """)
                        .params(request, result)
                        .param(reason)
                        .param(checked)
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    private void stillEnded() {
        assertThat(
                        count(
                                "tenant WHERE operation_status='ENDED' AND termination_type='CANCEL_REGISTRATION' AND master_issuance_status='NOT_ISSUED' AND ended_at=cleanup_completed_at"))
                .isOne();
        assertThat(count("infrastructure_job WHERE cancel_requested_at IS NOT NULL"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-06'")).isOne();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-05'")).isZero();
        assertThat(count("status_delivery_ack WHERE change_no=3 AND ack_at IS NULL"))
                .isOne();
    }

    private void race(Runnable one, Runnable two) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = List.of(one, two).stream()
                    .map(task -> pool.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        task.run();
                        return null;
                    }))
                    .toList();
            for (var done : futures) done.get(30, TimeUnit.SECONDS);
        }
    }

    @Test
    @DisplayName("F-TNT-19 E1·E2 두 Pod가 동시에 적용해도 현재 배포의 중단 이력과 아웃박스가 한 건이다")
    void concurrentApplication() throws Exception {
        race(apply::execute, apply::execute);
        apply.execute();
        stillEnded();
        assertThat(first().version()).isEqualTo(7);
        assertThat(count("outbox_event WHERE event_type='EV-TNT-07'")).isOne();
        assertThat(count("""
            deployment_cancel_request r JOIN infrastructure_job j USING(job_id)
            JOIN outbox_event o ON o.event_id=r.request_event_id
            WHERE o.event_type='EV-TNT-07' AND o.schema_version=1 AND o.tenant_id='001'
              AND o.message_key='001' AND o.topic='central.tenant.deployment-cancel-requested'
              AND o.payload->>'tenantId'=j.tenant_id AND o.payload->>'jobId'=j.job_id
              AND o.occurred_at=r.requested_at AND r.requested_at=j.cancel_requested_at
              AND (o.payload->>'requestedAt')::timestamptz=r.requested_at
              AND o.payload->>'requestedAt' LIKE '%+09:00' AND r.result IS NULL
            """)).isOne();
    }

    @Test
    @DisplayName("F-TNT-19 E2 적용 확정 발행 기록 저장 실패는 앞서 저장한 중단 요청 시각·이력·발행 기록까지 되돌린다")
    void rollback() {
        doThrow(new org.springframework.dao.DataIntegrityViolationException("적용 확정 발행 기록 저장 실패"))
                .doCallRealMethod()
                .when(outbox)
                .add(argThat(event -> "EV-TNT-02".equals(event.type().code())));
        apply.execute();
        assertThat(count("status_reservation WHERE status='RESERVED'")).isOne();
        assertThat(count("infrastructure_job WHERE cancel_requested_at IS NOT NULL"))
                .isZero();
        assertThat(count("deployment_cancel_request")).isZero();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-07'")).isZero();
        apply.execute();
        stillEnded();
        assertThat(count("deployment_cancel_request")).isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-TNT-19 등록 취소 전에 이미 결과가 확정된 배포는 중단하지 않는다")
    void finalJob(boolean completed) {
        deploy(completed);
        apply.execute();
        assertThat(count("tenant WHERE termination_type='CANCEL_REGISTRATION'")).isOne();
        assertThat(count("deployment_cancel_request")).isZero();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-07'")).isZero();
    }

    @Test
    @DisplayName("F-TNT-19 E3 EV-TNT-07 재전송은 원래 번호·시각·내용을 유지하며 수신용 재시도 4개와 DLT를 등록한다")
    void resend(
            @Autowired ApplicationContext context,
            @Autowired TransactionTemplate tx,
            @Autowired KafkaListenerEndpointRegistry listeners) {
        var topics = listeners.getAllListenerContainers().stream()
                .map(container -> container.getContainerProperties().getTopics())
                .flatMap(Arrays::stream)
                .filter(topic -> topic.startsWith(REPLY))
                .toList();
        String prefix = REPLY + ".tenant-central.";
        assertThat(topics)
                .containsExactlyInAnyOrder(
                        REPLY,
                        prefix + "retry-1000",
                        prefix + "retry-5000",
                        prefix + "retry-30000",
                        prefix + "retry-300000",
                        prefix + "dlt");
        apply.execute();
        UUID id = first();
        var sent = new ArrayList<String>();
        when(kafka.send(anyString(), anyString(), anyString())).thenAnswer(call -> {
            if (REQUEST.equals(call.getArgument(0))) sent.add(call.getArgument(2));
            return CompletableFuture.completedFuture(null);
        });
        var relay = context.getBean("outboxRelay");
        ReflectionTestUtils.invokeMethod(relay, "relay");
        tx.executeWithoutResult(status -> assertThat(outbox.resend(id)).isTrue());
        ReflectionTestUtils.invokeMethod(relay, "relay");
        assertThat(sent).hasSize(2);
        assertThat(sent.getLast()).isEqualTo(sent.getFirst());
        var envelope = json.readTree(sent.getFirst());
        assertThat(envelope.path("eventId").asString()).isEqualTo(id.toString());
        assertThat(envelope.path("occurredAt").asString()).endsWith("+09:00");
        assertThat(envelope.path("payload").size()).isEqualTo(3);
        assertThat(first()).isEqualTo(id);
    }

    @Test
    @DisplayName("F-TNT-19 E4 중단 실패 뒤 완료와 재처리에도 최초 사유와 확인 시각을 유지하고 EV-INF-01만 한 번 반영한다")
    void failedThenCompleted() {
        apply.execute();
        UUID id = first();
        var failed = event("EV-INF-03", payload(id, "CANCEL_FAILED", "실행 중"));
        handler.handle(failed, "001");
        deploy(true);
        deploy(true);
        handler.handle(failed, "001");
        reply(payload(id, "CANCEL_FAILED", "변경").put("checkedAt", LATER));
        reply(payload(id, "ALREADY_COMPLETED", null).put("checkedAt", LATER));
        outcome(id, "CANCEL_FAILED", "실행 중", CHECKED);
        assertThat(count("operation_history WHERE operation_type='JOB_RESULT'")).isOne();
        assertThat(count("infrastructure_job WHERE status='COMPLETED'")).isOne();
        stillEnded();
    }

    @Test
    @DisplayName("F-TNT-19 E4 별도 재시도는 한 건만 만들고 새 요청과 종전 요청의 역순 회신을 분리한다")
    void anotherAttempt() throws Exception {
        apply.execute();
        UUID old = first();
        retry.execute("001", job, old);
        assertThat(first()).isEqualTo(old);
        reply(payload(old, "CANCEL_FAILED", "중단 불가"));
        Runnable again = () -> retry.execute("001", job, old);
        race(again, again);
        UUID next = jdbc.sql("SELECT request_event_id FROM deployment_cancel_request WHERE request_event_id<>?")
                .param(old)
                .query(UUID.class)
                .single();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-07'")).isEqualTo(2);
        reply(payload(next, "CANCELLED", null).put("checkedAt", LATER));
        reply(payload(old, "ALREADY_FAILED", null));
        outcome(next, "CANCELLED", null, LATER);
        outcome(old, "CANCEL_FAILED", "중단 불가", CHECKED);
        assertThat(jdbc.sql("""
            SELECT r.requested_at=j.cancel_requested_at FROM deployment_cancel_request r
            JOIN infrastructure_job j USING(job_id) WHERE request_event_id=?
            """).param(old).query(Boolean.class).single()).isTrue();
        stillEnded();
    }

    @ParameterizedTest
    @CsvSource({"CANCELLED,", "ALREADY_COMPLETED,", "ALREADY_FAILED,", "ALREADY_FAILED,초기화 실패", "CANCEL_FAILED,실행 중"})
    @DisplayName("F-TNT-19 E4 중단 결과 네 종류는 대기 중인 배포 결과와 정리·회신 추적을 변경하지 않는다")
    void resultDoesNotDetermineDeployment(String result, String reason) {
        apply.execute();
        UUID id = first();
        reply(payload(id, result, reason));
        outcome(id, result, reason, CHECKED);
        assertThat(count("infrastructure_job WHERE status='WAITING' AND checked_at IS NULL"))
                .isOne();
        stillEnded();
    }

    @Test
    @DisplayName("F-TNT-19 E4 키·봉투·본문 또는 관할·작업·요청 번호가 다르면 반영하지 않는다")
    void mismatch() {
        apply.execute();
        UUID id = first();
        var ok = event("EV-INF-03", payload(id, "CANCELLED", null));
        handler.handle(ok, "002");
        assertThatThrownBy(() -> handler.handle(ok, null)).isInstanceOf(UnreadableEventException.class);
        var invalid = event("EV-INF-03", payload(id, "CANCELLED", null).put("tenantId", "01"));
        assertThatThrownBy(() -> handler.handle(invalid, "01")).isInstanceOf(UnreadableEventException.class);
        handler.handle(
                new EventEnvelope(numbers.nextUuid(), "EV-INF-03", 1, ok.occurredAt(), "002", ok.payload()), "002");
        handler.handle(event("EV-INF-03", payload(id, "CANCELLED", null).put("tenantId", "002")), "002");
        reply(payload(id, "CANCELLED", null).put("jobId", "other"));
        reply(payload(numbers.nextUuid(), "CANCELLED", null));
        assertThat(count("deployment_cancel_request WHERE result IS NULL")).isOne();
    }

    @Test
    @DisplayName("F-TNT-19 E4 형식 오류는 실패 토픽 대상으로 분리하고 유효한 회신만 최초 결과로 남긴다")
    void malformed() {
        apply.execute();
        UUID id = first();
        var missing = payload(id, "CANCELLED", null);
        missing.remove("failureReason");
        for (var bad : List.of(
                missing,
                payload(id, "CANCELLED", "오류"),
                payload(id, "ALREADY_COMPLETED", "오류"),
                payload(id, "CANCEL_FAILED", null),
                payload(id, "CANCEL_FAILED", "  "),
                payload(id, "ALREADY_FAILED", ""),
                payload(id, "UNKNOWN", null),
                payload(id, "CANCELLED", null).put("requestEventId", "bad"),
                payload(id, "CANCELLED", null).put("jobId", ""),
                payload(id, "CANCELLED", null).put("checkedAt", "2026-12-30T01:00:00Z"),
                payload(id, "CANCELLED", null).put("checkedAt", "2026-12-30T10:00:00.1234567+09:00"),
                payload(id, "CANCELLED", null).putNull("checkedAt"))) {
            assertThatThrownBy(() -> reply(bad)).isInstanceOf(UnreadableEventException.class);
        }
        reply(payload(id, "CANCELLED", null));
        outcome(id, "CANCELLED", null, CHECKED);
    }

    @Test
    @DisplayName("F-TNT-19 E4 같은 요청의 동시 회신은 결과·사유·시각을 한 건으로 보존한다")
    void concurrentResults() throws Exception {
        apply.execute();
        UUID id = first();
        race(
                () -> reply(payload(id, "CANCELLED", null)),
                () -> reply(payload(id, "CANCEL_FAILED", "실행 중").put("checkedAt", LATER)));
        String winner = jdbc.sql("SELECT result FROM deployment_cancel_request")
                .query(String.class)
                .single();
        if ("CANCELLED".equals(winner)) outcome(id, "CANCELLED", null, CHECKED);
        else outcome(id, "CANCEL_FAILED", "실행 중", LATER);
    }

    @Test
    @DisplayName("F-TNT-19 E4 중단 미회신 상태에서 배포 실패와 장애 해소가 겹쳐도 재배포하지 않는다")
    void recoveryRace() throws Exception {
        apply.execute();
        race(
                () -> deploy(false),
                () -> lifecycle.recovered(
                        event(
                                "EV-INF-02",
                                json.createObjectNode()
                                        .put("tenantId", "001")
                                        .put("jobId", job)
                                        .put("recoveredAt", LATER)),
                        "001"));
        assertThat(
                        count(
                                "infrastructure_job WHERE status='FAILED' AND failure_reason='배포 실패' AND recovery_notified_at IS NOT NULL"))
                .isOne();
        assertThat(count("deployment_cancel_request WHERE result IS NULL")).isOne();
        stillEnded();
    }
}
