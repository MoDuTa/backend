package com.moduta.tenant;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.testsupport.*;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.tenant.application.tenant.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-05·06 중지·종료 예정 관리, F-TNT-18 실제 상태 변경 이력 제공, F-TNT-19 예정 적용 */
@SpringBootTest(properties = {"spring.data.redis.connect-timeout=3s", "spring.data.redis.timeout=3s"})
@IntegrationTest
@AutoConfigureMockMvc
@Import(TenantStatusRefreshTestConfiguration.class)
class StatusReservationIntegrationTest {
    @Autowired
    MockMvc mvc;

    @MockitoBean
    KafkaTemplate<String, String> kafka;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplyStatusReservations apply;

    @Autowired
    PrepareTenant prepare;

    @Autowired
    RegisterTenant register;

    @Autowired
    JsonMapper json;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    RetryStatusDelivery retry;

    private static final String LOCAL = "/admin/tenant/tenants/001/pause-reservations";
    private static final String CENTRAL = "/central/tenant/tenants/001/pause-reservations";
    private static final String END = "/central/tenant/tenants/001/end-reservations";
    private static final String HISTORY = "/internal/tenant/tenants/001/status-histories";
    private static final String DOC = ",\"documentNo\":\"DOC\",\"receivedOn\":\"2026-12-27\"";
    private static final String CONFIRM = ",\"confirmText\":\"001\"";
    private static final String EARLY = ",\"effectiveAt\":\"2001-01-01T00:00:00+09:00\"";
    private static final String FUTURE = ",\"effectiveAt\":\"2099-01-01T00:00:00+09:00\"";

    @BeforeEach
    void seed() {
        var bounds = new TenantRegistration.Bounds(
                BigDecimal.valueOf(35), BigDecimal.valueOf(125), BigDecimal.valueOf(36), BigDecimal.valueOf(126));
        register.execute(
                new TenantRegistration.Form(
                        "시험시", "0123456789", bounds, "DOC", LocalDate.of(2026, 12, 23), List.of(), null, null),
                "central");
    }

    private void ready() {
        jdbc.sql("UPDATE infrastructure_job SET status='COMPLETED', checked_at=now()")
                .update();
        jdbc.sql("UPDATE tenant SET deployment_status='COMPLETED'").update();
        prepare.execute("001", UUID.randomUUID(), Instant.now());
    }

    private void pending() {
        jdbc.sql("""
            INSERT INTO activation_request(request_id,tenant_id,request_type,status,reason,submitted_by,submitted_at,
                is_policy_ready,pass_count,return_station_count,rentable_station_count,driver_count,migration_check)
            VALUES ('request','001','ACTIVATE','PENDING','test','local',now(),true,1,1,1,1,'NOT_TARGET')
            """).update();
    }

    private void active() {
        ready();
        pending();
        jdbc.sql(
                        "UPDATE activation_request SET status='ACCEPTED',handled_by='central',handled_at=now(),accepted_migration_check='NOT_TARGET'")
                .update();
        jdbc.sql("""
            INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,change_no,request_id)
            VALUES ('001','ACCEPT','CENTRAL_MASTER','central',3,'request')
            """).update();
        jdbc.sql("""
            INSERT INTO status_history(history_id,tenant_id,applied_no,previous_applied_no,operation_status,applied_at)
            SELECT history_id,tenant_id,3,2,'ACTIVE',now() FROM operation_history WHERE change_no=3
            """).update();
        jdbc.sql(
                        "UPDATE tenant SET operation_status='ACTIVE',latest_status_change_no=3,applied_status_change_no=3,version=3")
                .update();
    }

    private String value(String sql) {
        return jdbc.sql(sql).query(String.class).single();
    }

    private long version() {
        return Long.parseLong(value("SELECT version FROM tenant"));
    }

    private int count(String where) {
        return jdbc.sql("SELECT count(*) FROM " + where).query(Integer.class).single();
    }

    private void due() {
        jdbc.sql(
                        "UPDATE status_reservation SET effective_at=clock_timestamp()-interval '1 second' WHERE status='RESERVED'")
                .update();
    }

    private TrustedRequests local() {
        return fromGateway().user(TENANT_MASTER, "local").userTenant(new TenantId("001"));
    }

    private TrustedRequests central() {
        return fromGateway().user(CENTRAL_MASTER, "central");
    }

    private ResultActions send(String path, TrustedRequests actor, String body) throws Exception {
        return mvc.perform(
                post(path).with(actor).contentType("application/json").content(body));
    }

    private ResultActions change(String path, long version, String extra) throws Exception {
        String fields = path.startsWith(LOCAL) ? "" : DOC + (path.startsWith(END) ? CONFIRM : "");
        return send(
                path,
                path.startsWith(LOCAL) ? local() : central(),
                "{\"expectedVersion\":" + version + ",\"reason\":\"점검\"" + fields + extra + "}");
    }

    private void error(ResultActions call, int statusCode, String code) throws Exception {
        call.andExpect(status().is(statusCode)).andExpect(jsonPath("$.code").value(code));
    }

    @Test
    @DisplayName("F-TNT-05·06 E3 같은 기준 버전의 중지와 종료가 동시에 들어오면 한 건만 남긴다")
    void concurrentSchedule() throws Exception {
        active();
        var results = new ConcurrentLinkedQueue<Integer>();
        race(
                () -> results.add(change(LOCAL, 3, "").andReturn().getResponse().getStatus()),
                () -> results.add(change(END, 3, "").andReturn().getResponse().getStatus()));
        assertThat(results).containsExactlyInAnyOrder(201, 409);
        assertThat(count("status_reservation WHERE status='RESERVED'")).isOne();
        assertThat(count("operation_history WHERE operation_type='SCHEDULE'")).isOne();
        assertThat(count("outbox_event WHERE payload->>'changeType'='SCHEDULE'"))
                .isOne();
        assertThat(version()).isEqualTo(4);
    }

    @Test
    @DisplayName("F-TNT-19 E2 적용 도중 작업 이력을 저장할 수 없으면 전체 롤백하고 다음 회차에 한 번만 적용한다")
    void recoverAfterRollback() throws Exception {
        change(END, 1, "").andExpect(status().isCreated());
        due();
        // 작업 이력의 변경 번호 충돌로 예약을 닫은 직후 실패하게 한다.
        jdbc.sql(
                        "INSERT INTO operation_history(tenant_id,operation_type,actor_role,change_no) VALUES('001','CLEANUP','SYSTEM',3)")
                .update();
        apply.execute();
        assertThat(count("tenant WHERE operation_status='REGISTERED' AND applied_status_change_no=1"))
                .isOne();
        assertThat(count("status_reservation WHERE status='RESERVED'")).isOne();
        assertThat(count("status_history WHERE applied_no=3")).isZero();
        assertThat(count("outbox_event WHERE payload->>'changeNo'='3'")).isZero();
        jdbc.sql("DELETE FROM operation_history WHERE tenant_id='001' AND operation_type='CLEANUP' AND change_no=3")
                .update();
        apply.execute();
        assertThat(count("status_history WHERE applied_no=3")).isOne();
        assertThat(count("outbox_event WHERE payload->>'changeNo'='3'")).isOne();
    }

    @Test
    @DisplayName("F-TNT-19 E3 Kafka 발행 실패 후 같은 적용 번호와 이벤트 번호로 다시 보내고 상태를 되돌리지 않는다")
    void brokerFailure(@Autowired ApplicationContext context) throws Exception {
        change(END, 1, "").andExpect(status().isCreated());
        due();
        apply.execute();
        String event = value("SELECT event_id FROM status_delivery_ack WHERE change_no=3");
        var attempts = new ArrayList<String>();
        when(kafka.send(anyString(), anyString(), anyString())).thenAnswer(call -> {
            String message = call.getArgument(2);
            if (event.equals(json.readTree(message).path("eventId").asString())) {
                attempts.add(message);
                if (attempts.size() == 1) return CompletableFuture.failedFuture(new IllegalStateException("시험 발행 실패"));
            }
            return CompletableFuture.completedFuture(null);
        });
        var relay = context.getBean("outboxRelay");
        ReflectionTestUtils.invokeMethod(relay, "relay");
        assertThat(count("outbox_event WHERE payload->>'changeNo'='3' AND status='PENDING' AND attempt_count=1"))
                .isOne();
        assertThat(count("tenant WHERE operation_status='ENDED' AND applied_status_change_no=3"))
                .isOne();
        // 발송기는 JVM 시각을 쓰므로 DB 시계가 앞서도 지정한 이벤트의 재시도 시각이 이미 지났도록 한다.
        jdbc.sql("UPDATE outbox_event SET next_attempt_at='epoch' WHERE event_id=?::uuid")
                .param(event)
                .update();
        ReflectionTestUtils.invokeMethod(relay, "relay");
        assertThat(attempts).hasSize(2);
        assertThat(attempts.getFirst()).isEqualTo(attempts.getLast());
        assertThat(count("outbox_event WHERE payload->>'changeNo'='3' AND status='SENT' AND attempt_count=2"))
                .isOne();
        assertThat(count("status_history WHERE applied_no=3")).isOne();
    }

    @Test
    @DisplayName("F-TNT-18 E2 원본 조회 자체가 실패하면 503을 반환한다")
    void sourceUnavailable() {
        transaction.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.sql("SET LOCAL search_path TO pg_catalog").update();
            try {
                error(mvc.perform(get(HISTORY).with(fromService(STATISTICS))), 503, "TNT_SOURCE_UNAVAILABLE");
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
        });
    }

    @Test
    @DisplayName("API-TNT-09·10·23·26 없는 지역과 잘못된 버전·시각·번호는 저장하지 않는다")
    void invalidTypes() throws Exception {
        active();
        for (String version : List.of("3.9", "\"3\"", "null")) {
            error(
                    send(LOCAL, local(), "{\"expectedVersion\":" + version + ",\"reason\":\"점검\"}"),
                    400,
                    "TNT_INVALID_INPUT");
        }
        error(change(LOCAL, 3, ",\"effectiveAt\":\"bad\""), 400, "TNT_INVALID_INPUT");
        error(change(LOCAL + "/bad/replacements", 3, ""), 400, "TNT_INVALID_INPUT");
        error(change(CENTRAL.replace("001", "999"), 3, ""), 404, "TNT_TENANT_NOT_FOUND");
        error(
                send(END, central(), "{\"expectedVersion\":3,\"reason\":\"점검\",\"confirmText\":1" + DOC + "}"),
                400,
                "TNT_INVALID_INPUT");
        assertThat(count("status_reservation")).isZero();
    }

    @Test
    @DisplayName("F-TNT-05 기본·A1·A2 지자체가 등록·교체·취소하면 적용 번호는 유지하고 남은 예약 전체를 발행한다")
    void localChanges() throws Exception {
        active();
        var start = jdbc.sql("SELECT clock_timestamp()")
                .query(java.sql.Timestamp.class)
                .single()
                .toInstant();
        var response = change(LOCAL, 3, "")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.version").value(4))
                .andExpect(jsonPath("$.data.appliedNo").value(3))
                .andExpect(jsonPath("$.data.reservation.flags.isRentalAllowed").value(false))
                .andReturn()
                .getResponse();
        var at = OffsetDateTime.parse(json.readTree(response.getContentAsByteArray())
                .at("/data/reservation/effectiveAt")
                .asString());
        assertThat(at.toInstant()).isAfterOrEqualTo(start.plusSeconds(30)).isBefore(start.plusSeconds(35));
        change(LOCAL + "/4/replacements", 4, FUTURE)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.closedReservationNo").value(4))
                .andExpect(jsonPath("$.data.reservation.previousReservationNo").value(4));
        change(LOCAL + "/5/cancellations", 5, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reservation.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.reservation.closedChangeNo").value(6));
        apply.execute();
        assertThat(
                        count(
                                "operation_history WHERE operation_type='REPLACE' AND before_value->>'targetStatus'='PAUSED' AND after_value->>'effectiveAt' LIKE '2099-01-01%'"))
                .isOne();
        assertThat(
                        count(
                                "operation_history WHERE operation_type='CANCEL' AND before_value->>'effectiveAt' LIKE '2099-01-01%' AND after_value IS NULL"))
                .isOne();
        assertThat(value("SELECT string_agg(status,',' ORDER BY reservation_no) FROM status_reservation"))
                .isEqualTo("REPLACED,CANCELLED");
        assertThat(
                        value(
                                "SELECT operation_status||':'||applied_status_change_no||':'||latest_status_change_no FROM tenant"))
                .isEqualTo("ACTIVE:3:6");
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-TNT-02' AND payload->>'appliedNo'='3' AND payload->>'previousAppliedNo' IS NULL"))
                .isEqualTo(3);
        assertThat(
                        count(
                                "outbox_event WHERE payload->>'changeType'='CANCEL' AND payload->>'reservation' IS NULL AND payload->>'closedReservationNo'='5'"))
                .isOne();
        assertThat(
                        count(
                                "outbox_event WHERE payload->>'changeType'='REPLACE' AND payload#>>'{reservation,reservationNo}'='5' AND payload->>'closedReservationNo'='4'"))
                .isOne();
    }

    @Test
    @DisplayName("F-TNT-05 E1 중앙은 지역 예약을 교체하고 지역은 중앙 조치를 교체·취소하지 못한다")
    void ownership() throws Exception {
        error(change(LOCAL, 1, ""), 409, "TNT_STATUS_NOT_ALLOWED");
        active();
        change(LOCAL, 3, "").andExpect(status().isCreated());
        change(CENTRAL + "/4/replacements", 4, FUTURE).andExpect(status().isCreated());
        for (String action : List.of("replacements", "cancellations"))
            error(change(LOCAL + "/5/" + action, 5, ""), 403, "TNT_FORBIDDEN");
        change(CENTRAL + "/5/cancellations", 5, "").andExpect(status().isOk());
        assertThat(count("operation_history WHERE document_no='DOC' AND received_on='2026-12-27'"))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-TNT-05·06 E1 관할·역할·공문·확인 문구와 사유가 잘못되면 저장하지 않는다")
    void invalid() throws Exception {
        String body = "{\"expectedVersion\":1,\"reason\":\"점검\"";
        error(send(LOCAL.replace("001", "002"), local(), body + "}"), 403, "TNT_TENANT_SCOPE_DENIED");
        error(send(END, local(), body + DOC + CONFIRM + "}"), 403, "TNT_FORBIDDEN");
        error(send(LOCAL, central(), body + "}"), 403, "TNT_FORBIDDEN");
        for (String path : List.of(CENTRAL, END)) {
            error(send(path, central(), body + "}"), 400, "TNT_DOCUMENT_REQUIRED");
            error(send(path, central(), body + DOC.replace("DOC", " ") + "}"), 400, "TNT_DOCUMENT_REQUIRED");
        }
        error(send(END, central(), body + DOC + CONFIRM.replace("001", "002") + "}"), 400, "TNT_CONFIRM_TEXT_MISMATCH");
        error(send(END, central(), body.replace("점검", " ") + DOC + CONFIRM + "}"), 400, "TNT_INVALID_INPUT");
        assertThat(count("status_reservation")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {LOCAL, CENTRAL, END})
    @DisplayName("F-TNT-05·06 E2·E3 최소 대기 미달, 버전·종류·번호 충돌과 기한 도래 시 원래 예약을 유지한다")
    void conflicts(String path) throws Exception {
        active();
        change(path, 3, EARLY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TNT_EFFECTIVE_AT_TOO_EARLY"))
                .andExpect(jsonPath("$.details.earliestEffectiveAt").isString())
                .andExpect(jsonPath("$.requestId").isNotEmpty());
        change(path, 3, FUTURE).andExpect(status().isCreated());
        error(change(path, 3, ""), 409, "TNT_VERSION_CONFLICT");
        error(change(path, 4, ""), 409, "TNT_RESERVATION_CONFLICT");
        error(
                change(path + "/4/replacements", 4, EARLY)
                        .andExpect(jsonPath("$.details.earliestEffectiveAt").isString()),
                409,
                "TNT_EFFECTIVE_AT_TOO_EARLY");
        error(
                change(path + "/6/cancellations", 4, "")
                        .andExpect(jsonPath("$.details").doesNotHaveJsonPath()),
                409,
                "TNT_RESERVATION_CONFLICT");
        error(change((path.equals(END) ? CENTRAL : END) + "/4/cancellations", 4, ""), 409, "TNT_RESERVATION_CONFLICT");
        due();
        error(change(path + "/4/replacements", 4, ""), 409, "TNT_RESERVATION_ALREADY_DUE");
        error(change(path + "/4/cancellations", 4, ""), 409, "TNT_RESERVATION_ALREADY_DUE");
        assertThat(version()).isEqualTo(4);
        assertThat(value("SELECT status FROM status_reservation")).isEqualTo("RESERVED");
        assertThat(count("operation_history WHERE operation_type IN ('CANCEL','REPLACE')"))
                .isZero();
    }

    @Test
    @DisplayName("F-TNT-05 E2 안내 시각은 재요청 때 이미 이르다. 즉시는 빈 문자열 대신 생략하거나 null로 보낸다")
    void retryEarliest() throws Exception {
        active();
        var response = change(LOCAL, 3, EARLY)
                .andExpect(status().isConflict())
                .andReturn()
                .getResponse();
        var earliest = json.readTree(response.getContentAsByteArray())
                .at("/details/earliestEffectiveAt")
                .asString();
        error(change(LOCAL, 3, ",\"effectiveAt\":\"" + earliest + "\""), 409, "TNT_EFFECTIVE_AT_TOO_EARLY");
        error(
                change(LOCAL, 3, ",\"effectiveAt\":\"\"")
                        .andExpect(jsonPath("$.details").doesNotHaveJsonPath()),
                400,
                "TNT_INVALID_INPUT");
        change(LOCAL, 3, "").andExpect(status().isCreated());
        change(LOCAL + "/4/replacements", 4, ",\"effectiveAt\":null").andExpect(status().isCreated());
    }

    @Test
    @DisplayName("F-TNT-06 A1·A2, F-TNT-19 E1 종료 예약의 교체와 취소는 대기 요청을 무효화하지 않는다")
    void changeEnd() throws Exception {
        ready();
        pending();
        change(END, version(), "").andExpect(status().isCreated());
        change(END + "/3/replacements", version(), FUTURE).andExpect(status().isCreated());
        change(END + "/4/cancellations", version(), "").andExpect(status().isOk());
        apply.execute();
        assertThat(value("SELECT status FROM activation_request")).isEqualTo("PENDING");
        assertThat(value("SELECT operation_status FROM tenant")).isEqualTo("READY");
        assertThat(count("status_history")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-TNT-19 등록 취소는 즉시 정리 완료하고 지도에서 숨긴다. F-TNT-06 E1 종료 후 다시 예약할 수 없다")
    void registrationCancellation() throws Exception {
        change(END, 1, "").andExpect(status().isCreated());
        apply.execute();
        assertThat(version()).isEqualTo(2);
        due();
        apply.execute();
        apply.execute();
        assertThat(count("tenant WHERE termination_type='CANCEL_REGISTRATION' AND ended_at=cleanup_completed_at"))
                .isOne();
        assertThat(count("operation_history WHERE operation_type='CLEANUP'")).isOne();
        assertThat(
                        count(
                                "outbox_event WHERE payload->>'terminationType'='CANCEL_REGISTRATION' AND payload#>>'{flags,isMapVisible}'='false' AND payload->>'appliedAt'=payload->>'endedAt'"))
                .isOne();
        error(change(END, version(), ""), 409, "TNT_STATUS_NOT_ALLOWED");
    }

    @Test
    @DisplayName("F-TNT-19 종료 예약 뒤에 준비되면 일반 종료하며 대기 요청을 무효화한다")
    void preparedAfterScheduling() throws Exception {
        change(END, 1, "").andExpect(status().isCreated());
        ready();
        pending();
        due();
        apply.execute();
        assertThat(
                        count(
                                "tenant WHERE termination_type='NORMAL' AND ended_at IS NOT NULL AND cleanup_completed_at IS NULL"))
                .isOne();
        assertThat(value("SELECT status FROM activation_request")).isEqualTo("INVALID");
        assertThat(count("operation_history WHERE operation_type='INVALIDATE'")).isOne();
        assertThat(count("status_history WHERE operation_status='ENDED' AND applied_no=4 AND previous_applied_no=3"))
                .isOne();
    }

    private void race(Callable<?> first, Callable<?> second) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = pool.submit(() -> {
                start.await();
                return first.call();
            });
            var two = pool.submit(() -> {
                start.await();
                return second.call();
            });
            one.get(15, TimeUnit.SECONDS);
            two.get(15, TimeUnit.SECONDS);
        }
    }

    @Test
    @DisplayName("F-TNT-19 E1·E2 두 Pod와 재시작이 겹쳐도 중지 적용과 통지는 한 번이고 재개·종료가 가능하다")
    void applyOnce() throws Exception {
        active();
        change(CENTRAL, 3, "").andExpect(status().isCreated());
        due();
        race(
                () -> {
                    apply.execute();
                    return null;
                },
                () -> {
                    apply.execute();
                    return null;
                });
        apply.execute();
        assertThat(
                        count(
                                "tenant WHERE operation_status='PAUSED' AND status_actor_role='CENTRAL_MASTER' AND ended_at IS NULL AND applied_status_change_no=5"))
                .isOne();
        assertThat(count("operation_history WHERE operation_type='APPLY' AND reason='점검' AND reservation_no=4"))
                .isOne();
        assertThat(
                        count(
                                "outbox_event WHERE payload->>'changeType'='APPLY' AND payload->>'closedReservationNo'='4' AND payload->>'previousAppliedNo'='3' AND payload->>'reservation' IS NULL"))
                .isOne();
        assertThat(
                        count(
                                "operation_history WHERE operation_type='APPLY' AND actor_role='SYSTEM' AND actor_id IS NULL AND after_value->>'statusActorRole'='CENTRAL_MASTER'"))
                .isOne();
        assertThat(count("status_delivery_ack WHERE change_no=5")).isOne();
        change(END, version(), "").andExpect(status().isCreated());
        due();
        apply.execute();
        assertThat(count("tenant WHERE termination_type='NORMAL' AND operation_status='ENDED'"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"replacements", "cancellations"})
    @DisplayName("F-TNT-05 E3·F-TNT-19 E2 처리 중 기한을 넘긴 변경은 롤백하고 다른 트랜잭션이 원 예약을 적용한다")
    void lateSave(String action) throws Exception {
        active();
        change(LOCAL, 3, "").andExpect(status().isCreated());
        jdbc.sql("UPDATE status_reservation SET effective_at=clock_timestamp()+interval '1 second'")
                .update();
        var saved = new CountDownLatch(1);
        var attempted = new CountDownLatch(1);
        race(
                () -> {
                    assertThatThrownBy(() -> transaction.executeWithoutResult(s -> {
                                try {
                                    change(LOCAL + "/4/" + action, 4, "")
                                            .andExpect(status().is(action.equals("replacements") ? 201 : 200));
                                    saved.countDown();
                                    assertThat(attempted.await(8, TimeUnit.SECONDS))
                                            .isTrue();
                                } catch (Exception e) {
                                    throw new IllegalStateException(e);
                                }
                            }))
                            .isInstanceOf(com.moduta.common.core.error.BusinessException.class);
                    return null;
                },
                () -> {
                    assertThat(saved.await(5, TimeUnit.SECONDS)).isTrue();
                    jdbc.sql(
                                    "SELECT pg_sleep(greatest(0,extract(epoch FROM effective_at-clock_timestamp()))) FROM status_reservation WHERE reservation_no=4")
                            .query((r, n) -> true)
                            .single();
                    attempted.countDown();
                    apply.execute();
                    return null;
                });
        assertThat(count("status_reservation WHERE reservation_no=4 AND status='APPLIED'"))
                .isOne();
        assertThat(count("operation_history WHERE operation_type IN ('CANCEL','REPLACE')"))
                .isZero();
        assertThat(count("outbox_event WHERE payload->>'changeType' IN ('CANCEL','REPLACE')"))
                .isZero();
    }

    @Test
    @DisplayName("F-TNT-19 E3 발행 대기·회신 지연에도 같은 번호의 아웃박스를 유지하고 확정을 반복하지 않는다")
    void retrySameEvent() throws Exception {
        change(END, 1, "").andExpect(status().isCreated());
        due();
        apply.execute();
        var event = value("SELECT event_id FROM status_delivery_ack WHERE change_no=3");
        jdbc.sql("UPDATE outbox_event SET status='SENT',sent_at=now() WHERE event_id=?::uuid")
                .param(event)
                .update();
        jdbc.sql("UPDATE status_delivery_ack SET next_attempt_at=now() WHERE change_no=3")
                .update();
        retry.execute();
        apply.execute();
        assertThat(value("SELECT event_id FROM status_delivery_ack WHERE change_no=3"))
                .isEqualTo(event);
        assertThat(count("status_delivery_ack WHERE change_no=3 AND attempt_count=1"))
                .isOne();
        assertThat(count("outbox_event WHERE payload->>'changeNo'='3'")).isOne();
        assertThat(count("status_history WHERE applied_no=3")).isOne();
    }

    @Test
    @DisplayName("F-TNT-18 최초·번호·기간 조회는 철거 후에도 실제 전이만 준다. 예정·지도 번호는 건너뛴다")
    void histories() throws Exception {
        active();
        change(END, 3, "").andExpect(status().isCreated());
        due();
        apply.execute();
        jdbc.sql("UPDATE tenant SET cleanup_completed_at=now(),latest_status_change_no=6")
                .update();
        jdbc.sql(
                        "INSERT INTO operation_history(tenant_id,operation_type,actor_role,change_no) VALUES('001','CLEANUP','SYSTEM',6)")
                .update();
        jdbc.sql(
                        "INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at,checked_at) VALUES('removed','001','TEARDOWN','COMPLETED',now(),now())")
                .update();
        mvc.perform(get(HISTORY).with(fromService(MILEAGE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedNo").value(5))
                .andExpect(jsonPath("$.data.isComplete").value(true))
                .andExpect(jsonPath("$.data.histories.length()").value(4))
                .andExpect(jsonPath("$.data.histories[0].operationStatus").value("REGISTERED"));
        mvc.perform(get(HISTORY).param("afterAppliedNo", "3").with(fromService(STATISTICS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isComplete").value(true))
                .andExpect(jsonPath("$.data.histories.length()").value(1))
                .andExpect(jsonPath("$.data.histories[0].previousAppliedNo").value(3))
                .andExpect(jsonPath("$.data.histories[0].appliedNo").value(5));
        var from = value(
                "SELECT to_char(applied_at AT TIME ZONE 'UTC','YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"') FROM status_history WHERE applied_no=2");
        var to = value(
                "SELECT to_char(applied_at AT TIME ZONE 'UTC','YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"') FROM status_history WHERE applied_no=5");
        mvc.perform(get(HISTORY).param("from", from).param("to", to).with(fromService(FIELD_OPS, new TenantId("001"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.histories.length()").value(2))
                .andExpect(jsonPath("$.data.histories[0].operationStatus").value("READY"))
                .andExpect(jsonPath("$.data.histories[1].operationStatus").value("ACTIVE"));
    }

    @Test
    @DisplayName("F-TNT-18 E1 관할·호출자 확인과 기간·번호 입력 검증")
    void scope() throws Exception {
        error(
                mvc.perform(get(HISTORY).with(fromService(FIELD_OPS, new TenantId("002")))),
                403,
                "TNT_TENANT_SCOPE_DENIED");
        error(mvc.perform(get(HISTORY).with(fromService(BILLING))), 403, "TNT_CALLER_DENIED");
        error(mvc.perform(get(HISTORY.replace("001", "999")).with(fromService(MILEAGE))), 404, "TNT_TENANT_NOT_FOUND");
        String at = "2026-01-01T00:00:00Z";
        for (var query : List.of(
                get(HISTORY).param("afterAppliedNo", "-1"),
                get(HISTORY).param("from", at),
                get(HISTORY).param("to", at),
                get(HISTORY).param("from", at).param("to", at),
                get(HISTORY)
                        .param("from", at)
                        .param("to", "2027-01-01T00:00:00Z")
                        .param("afterAppliedNo", "0")))
            error(mvc.perform(query.with(fromService(STATISTICS))), 400, "TNT_INVALID_INPUT");
    }

    @Test
    @DisplayName("F-TNT-18 E2 기간은 시작 포함·끝 제외이며 마지막 실제 전이가 빠지면 그 직전 적용 번호를 알린다")
    void incompletePeriod() throws Exception {
        active();
        change(END, 3, "").andExpect(status().isCreated());
        due();
        apply.execute();
        jdbc.sql("""
            UPDATE status_history SET applied_at = timestamptz '2026-12-28 00:00:00+00' + applied_no * interval '1 second'
            WHERE tenant_id='001'
            """).update();
        String readyAt = "2026-12-28T00:00:02Z";
        String activeAt = "2026-12-28T00:00:03Z";
        String afterEnd = "2026-12-28T00:00:06Z";
        period(activeAt, afterEnd)
                .andExpect(jsonPath("$.data.isComplete").value(true))
                .andExpect(jsonPath("$.data.incompleteAfterAppliedNo").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.histories.length()").value(2))
                .andExpect(jsonPath("$.data.histories[0].appliedNo").value(3))
                .andExpect(jsonPath("$.data.histories[1].appliedNo").value(5));

        assertThat(jdbc.sql("DELETE FROM status_history WHERE tenant_id='001' AND applied_no=5")
                        .update())
                .isOne();
        period(activeAt, afterEnd)
                .andExpect(jsonPath("$.data.appliedNo").value(5))
                .andExpect(jsonPath("$.data.isComplete").value(false))
                .andExpect(jsonPath("$.data.incompleteAfterAppliedNo").value(3))
                .andExpect(jsonPath("$.data.histories.length()").value(1))
                .andExpect(jsonPath("$.data.histories[0].appliedNo").value(3));
        period(readyAt, activeAt)
                .andExpect(jsonPath("$.data.isComplete").value(true))
                .andExpect(jsonPath("$.data.incompleteAfterAppliedNo").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.histories.length()").value(1))
                .andExpect(jsonPath("$.data.histories[0].appliedNo").value(2));
    }

    private ResultActions period(String from, String to) throws Exception {
        return mvc.perform(get(HISTORY).param("from", from).param("to", to).with(fromService(STATISTICS)))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-TNT-18 E2 현재 번호에 도달하지 못하거나 요청 번호와 직전 번호가 다르면 불완전 구간을 알린다")
    void incomplete() throws Exception {
        active();
        change(END, 3, "").andExpect(status().isCreated());
        due();
        apply.execute();
        mvc.perform(get(HISTORY).param("afterAppliedNo", "4").with(fromService(MILEAGE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isComplete").value(false))
                .andExpect(jsonPath("$.data.incompleteAfterAppliedNo").value(4));
        jdbc.sql("DELETE FROM status_history WHERE applied_no=5").update();
        mvc.perform(get(HISTORY).param("afterAppliedNo", "0").with(fromService(STATISTICS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isComplete").value(false))
                .andExpect(jsonPath("$.data.incompleteAfterAppliedNo").value(3));
    }
}
