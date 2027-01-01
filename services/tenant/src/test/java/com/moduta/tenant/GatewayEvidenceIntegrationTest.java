package com.moduta.tenant;

import static com.moduta.common.core.user.UserRole.CENTRAL_MASTER;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.tenant.application.tenant.*;
import com.moduta.tenant.domain.tenant.GatewayEvidence;
import com.moduta.tenant.domain.tenant.GatewayEvidence.*;
import com.moduta.tenant.domain.tenant.RentalHandoverCheck.*;
import com.moduta.tenant.domain.tenant.RentalHandoverChecks;
import com.moduta.tenant.infra.event.consume.GatewayEvidenceHandler;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-TNT-12 정리 확인. 실제 종료 이력과 두 토픽의 대조를 PostgreSQL에서 확인한다. */
@IntegrationTest
@SpringBootTest
@Import(TenantStatusRefreshTestConfiguration.class)
class GatewayEvidenceIntegrationTest {
    private static final String CHECKED = "2027-01-15T10:00:00+09:00";
    private static final String VERIFIED = "2027-01-15T10:01:00.123456+09:00";
    private static final String INVALIDATED = "2027-01-15T10:02:00+09:00";
    private static final Instant NOW = OffsetDateTime.parse(INVALIDATED).toInstant();

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    BusinessNumbers numbers;

    @Autowired
    GatewayEvidenceHandler handler;

    @Autowired
    GetGatewayEvidence get;

    @Autowired
    RentalHandoverChecks rentals;

    @MockitoBean
    DatabaseTime time;

    @BeforeEach
    void ended(
            @Autowired RegisterTenant register,
            @Autowired ManageEndReservation end,
            @Autowired ApplyStatusReservations apply) {
        when(time.now()).thenAnswer(call -> Instant.now());
        var bounds = new TenantRegistration.Bounds(
                BigDecimal.valueOf(35), BigDecimal.valueOf(125), BigDecimal.valueOf(36), BigDecimal.valueOf(126));
        register.execute(
                new TenantRegistration.Form(
                        "시험시", "0123456789", bounds, "DOC", LocalDate.of(2026, 12, 23), List.of(), null, null),
                "central");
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
        apply.execute();
        assertThat(count("tenant WHERE operation_status='ENDED' AND applied_status_change_no=3"))
                .isOne();
        when(time.now()).thenReturn(NOW);
    }

    private void rental(Type type, int round, Instant checkedAt) {
        int count = type == Type.ZERO_HISTORY ? 0 : 1;
        boolean linked = type == Type.WITH_HISTORY || type == Type.EXPIRED_ONLY;
        var admin = new RoleResult(count, true);
        var results = new QueryResults(new RoleResult(linked ? 1 : 0, true), admin, admin);
        var verification = new Verification(
                round,
                true,
                NOW.minusSeconds(1800),
                count,
                count,
                0,
                0,
                results,
                true,
                NOW.minusSeconds(1200),
                null,
                linked,
                type == Type.WITH_HISTORY);
        var row = rentals.current("001", 3, false).orElseThrow();
        assertThat(rentals.claim(row, checkedAt)).isTrue();
        assertThat(rentals.finish(
                        rentals.current("001", 3, false).orElseThrow(), Status.CHECKED, verification, checkedAt))
                .isTrue();
    }

    private boolean matchesHistory(String id) {
        return find(id).matches(
                        new Basis("001", 3, Type.WITH_HISTORY, 7L, null),
                        observation(new Key("001", 3, id, 7L), 200, null));
    }

    private int count(String from) {
        return jdbc.sql("SELECT count(*) FROM " + from).query(Integer.class).single();
    }

    private ObjectNode scope(String id) {
        return json.createObjectNode()
                .put("tenantId", "001")
                .put("endAppliedNo", 3)
                .put("evidenceId", id)
                .put("verifyRound", 7);
    }

    private ObjectNode completed(String id) {
        var result = scope(id)
                .put("observationId", "obs-" + id)
                .put("verifiedAt", VERIFIED)
                .put("verificationType", "WITH_HISTORY")
                .putNull("deploymentEvidenceId");
        var pods = result.putArray("gatewayResults");
        for (String uid : List.of("pod-1", "pod-2")) {
            pods.addObject()
                    .put("podUid", uid)
                    .put("configVersion", "v1")
                    .put("checkedAt", CHECKED)
                    .put("regionalDetailStatus", 410)
                    .put("regionalForwardCount", 0)
                    .put("centralRouteVerified", true)
                    .put("centralDetailStatus", 200)
                    .putNull("centralResponseCode")
                    .put("otherTenantsPassed", true);
        }
        return result;
    }

    private ObjectNode invalid(String id) {
        return scope(id).put("reason", "HISTORY_ACCESS_CHANGED").put("invalidatedAt", INVALIDATED);
    }

    private EventEnvelope event(String type, ObjectNode payload) {
        return new EventEnvelope(numbers.nextUuid(), type, 1, OffsetDateTime.parse(INVALIDATED), "001", payload);
    }

    private void verify(ObjectNode payload) {
        handler.verified(event("EV-INF-04", payload), "001");
    }

    private void invalidate(ObjectNode payload) {
        handler.invalidated(event("EV-INF-05", payload), "001");
    }

    private GatewayEvidence find(String id) {
        return get.execute("001", 3, id).orElseThrow();
    }

    private static Pod pod(String uid, int status, String code) {
        return new Pod(uid, "v1", 410, 0, true, status, code, true, CHECKED);
    }

    private static Observation observation(Key key, int status, String code) {
        return new Observation(
                key,
                "obs-" + key.evidenceId(),
                "v1",
                Set.of(pod("pod-2", status, code), pod("pod-1", status, code)),
                OffsetDateTime.parse(VERIFIED).toInstant());
    }

    private ObjectNode completedFor(String id, Type type, int status, String code) {
        var payload = completed(id).put("verificationType", type.name());
        if (type == Type.NEVER_DEPLOYED) payload.putNull("verifyRound").put("deploymentEvidenceId", "dep");
        for (var p : payload.path("gatewayResults")) {
            ((ObjectNode) p).put("centralDetailStatus", status).put("centralResponseCode", code);
        }
        return payload;
    }

    @ParameterizedTest
    @CsvSource({
        "WITH_HISTORY,200,",
        "ZERO_HISTORY,404,RNT_RIDE_NOT_FOUND",
        "WITHDRAWN_ONLY,404,RNT_RIDE_NOT_FOUND",
        "EXPIRED_ONLY,404,RNT_RIDE_NOT_FOUND",
        "NEVER_DEPLOYED,409,RNT_DETAIL_NOT_SWITCHED"
    })
    @DisplayName("F-TNT-12 EV-INF-04 다섯 유형의 실제 응답과 차수·독립 관측·미배포 근거를 함께 확인한다")
    void types(Type type, int status, String code) {
        boolean never = type == Type.NEVER_DEPLOYED;
        if (!never) rental(type, 7, NOW);
        verify(completedFor("A", type, status, code));
        var basis = new Basis("001", 3, type, never ? null : 7L, never ? "dep" : null);
        var seen = observation(new Key("001", 3, "A", never ? null : 7L), status, code);
        if (never) {
            assertThat(find("A").matches(basis, seen)).isFalse();
            jdbc.sql(
                            "UPDATE infrastructure_job SET status='FAILED',checked_at=now(),failure_reason='실행 전 중단' WHERE job_type='DEPLOY'")
                    .update();
            assertThat(find("A").matches(basis, seen)).isFalse();
            jdbc.sql("UPDATE deployment_cancel_request SET result='CANCELLED',checked_at=now()")
                    .update();
        }
        var saved = find("A");
        assertThat(saved.matches(basis, seen)).isTrue();
        assertThat(saved.matches(null, seen)).isFalse();
        assertThat(saved.matches(basis, null)).isFalse();
        assertThat(saved.matches(new Basis("001", 3, type, 8L, null), seen)).isFalse();
        assertThat(saved.matches(new Basis("001", 3, type, null, "other"), seen))
                .isFalse();
        assertThat(saved.matches(new Basis("002", 3, type, basis.verifyRound(), basis.deploymentEvidenceId()), seen))
                .isFalse();
        assertThat(saved.matches(new Basis("001", 4, type, basis.verifyRound(), basis.deploymentEvidenceId()), seen))
                .isFalse();
        if (never) {
            jdbc.sql("UPDATE status_delivery_ack SET ack_at=now() WHERE tenant_id='001'")
                    .update();
            assertThat(find("A").matches(basis, seen)).isFalse();
            jdbc.sql("UPDATE status_delivery_ack SET ack_at=NULL WHERE tenant_id='001'")
                    .update();
            jdbc.sql("UPDATE tenant SET termination_type='NORMAL'").update();
            assertThat(find("A").matches(basis, seen)).isFalse();
            invalidate(invalid("A").putNull("verifyRound"));
        } else {
            invalidate(invalid("A"));
        }
        assertThat(find("A").completion()).isEqualTo(saved.completion());
        assertThat(find("A").matches(basis, seen)).isFalse();
    }

    @Test
    @DisplayName("F-TNT-12 미배포 근거와 모순되는 실제 차수가 남으면 최근 Rental 확인 실패 후에도 보류한다")
    void neverDeployedWithRentalRound() {
        verify(completedFor("A", Type.NEVER_DEPLOYED, 409, "RNT_DETAIL_NOT_SWITCHED"));
        jdbc.sql(
                        "UPDATE infrastructure_job SET status='FAILED',checked_at=now(),failure_reason='실행 전 중단' WHERE job_type='DEPLOY'")
                .update();
        jdbc.sql("UPDATE deployment_cancel_request SET result='CANCELLED',checked_at=now()")
                .update();
        var basis = new Basis("001", 3, Type.NEVER_DEPLOYED, null, "dep");
        var seen = observation(new Key("001", 3, "A", null), 409, "RNT_DETAIL_NOT_SWITCHED");
        assertThat(find("A").matches(basis, seen)).isTrue();
        rental(Type.WITH_HISTORY, 7, NOW.minusSeconds(60));
        assertThat(find("A").matches(basis, seen)).isFalse();
        assertThat(rentals.claim(rentals.current("001", 3, false).orElseThrow(), NOW))
                .isTrue();
        assertThat(rentals.finish(rentals.current("001", 3, false).orElseThrow(), Status.FAILED, null, NOW))
                .isTrue();
        assertThat(find("A").matches(basis, seen)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    @DisplayName("F-TNT-12 두 Pod 중 하나라도 Rental 전환 전에 확인하면 독립 관측과 일치해도 보류한다")
    void beforeSwitch(int index) {
        rental(Type.WITH_HISTORY, 7, NOW);
        var payload = completed("A");
        String early = "2027-01-15T09:41:59.999999+09:00";
        ((ObjectNode) payload.path("gatewayResults").get(index)).put("checkedAt", early);
        verify(payload);
        var saved = find("A");
        var seen = new Observation(
                new Key("001", 3, "A", 7L),
                "obs-A",
                "v1",
                Set.of(
                        new Pod("pod-" + (index + 1), "v1", 410, 0, true, 200, null, true, early),
                        pod("pod-" + (2 - index), 200, null)),
                OffsetDateTime.parse(VERIFIED).toInstant());
        assertThat(saved.matches(new Basis("001", 3, Type.WITH_HISTORY, 7L, null), seen))
                .isFalse();
        assertThat(saved.invalidation()).isNull();
    }

    @Test
    @DisplayName("F-TNT-12 EV-INF-04 관측 번호와 설정이 같아도 대상 Pod·실제 처리·승인 버전·유형이 다르면 보류한다")
    void independentEvidence() {
        rental(Type.WITH_HISTORY, 7, NOW);
        verify(completed("A"));
        var saved = find("A");
        var basis = new Basis("001", 3, Type.WITH_HISTORY, 7L, null);
        var seen = observation(new Key("001", 3, "A", 7L), 200, null);
        assertThat(saved.matches(basis, seen)).isTrue();
        assertThat(saved.matches(basis, new Observation(seen.key(), "obs-A", "v2", seen.results(), seen.verifiedAt())))
                .isFalse();
        assertThat(saved.matches(
                        basis,
                        new Observation(
                                seen.key(),
                                "obs-A",
                                "v1",
                                Set.of(pod("pod-1", 200, null), pod("pod-3", 200, null)),
                                seen.verifiedAt())))
                .isFalse();
        assertThat(saved.matches(basis, new Observation(seen.key(), "other", "v1", seen.results(), seen.verifiedAt())))
                .isFalse();
        assertThat(saved.matches(basis, observation(seen.key(), 404, "RNT_RIDE_NOT_FOUND")))
                .isFalse();
        assertThat(saved.matches(new Basis("001", 3, Type.EXPIRED_ONLY, 7L, null), seen))
                .isFalse();
        assertThat(saved.matches(basis, observation(new Key("001", 3, "B", 7L), 200, null)))
                .isFalse();
    }

    @Test
    @DisplayName("F-TNT-12 EV-INF-04 현재 종료 건의 Rental 전환 차수가 일치해야 하며 새 차수로 바뀌면 이전 증빙은 보류한다")
    void currentRentalRound() {
        verify(completed("A"));
        assertThat(matchesHistory("A")).isFalse();
        rental(Type.WITH_HISTORY, 6, NOW.minusSeconds(60));
        assertThat(matchesHistory("A")).isFalse();
        rental(Type.WITH_HISTORY, 7, NOW.minusSeconds(30));
        assertThat(matchesHistory("A")).isTrue();
        rental(Type.WITH_HISTORY, 8, NOW);
        verify(completed("A"));
        assertThat(matchesHistory("A")).isFalse();
        assertThat(find("A").invalidation()).isNull();
        verify(completed("B").put("verifyRound", 8));
        assertThat(find("B")
                        .matches(
                                new Basis("001", 3, Type.WITH_HISTORY, 8L, null),
                                observation(new Key("001", 3, "B", 8L), 200, null)))
                .isTrue();
    }

    @ParameterizedTest
    @EnumSource(
            value = Status.class,
            names = {"FAILED", "INVALID", "MISMATCH", "NO_RECORD"})
    @DisplayName("F-TNT-12 최근 Rental 확인 중 또는 실패 후에는 직전 정상 기록이 남아 있어도 보류하고 재확인으로 복구한다")
    void failedRefresh(Status failure) {
        rental(Type.WITH_HISTORY, 7, NOW.minusSeconds(60));
        verify(completed("A"));
        assertThat(matchesHistory("A")).isTrue();
        var row = rentals.current("001", 3, false).orElseThrow();
        assertThat(rentals.claim(row, NOW.minusSeconds(10))).isTrue();
        assertThat(matchesHistory("A")).isFalse();
        assertThat(rentals.finish(rentals.current("001", 3, false).orElseThrow(), failure, null, NOW))
                .isTrue();
        assertThat(matchesHistory("A")).isFalse();
        assertThat(find("A").invalidation()).isNull();
        assertThat(count("rental_handover_check WHERE rental_checked_at IS NOT NULL"))
                .isOne();
        rental(Type.WITH_HISTORY, 7, NOW);
        assertThat(matchesHistory("A")).isTrue();
    }

    @Test
    @DisplayName("F-TNT-12 같은 한국 날짜의 10분 경계와 자정·미래 시각을 DB 판정 시각으로 확인하며 만료로 무효화하지 않는다")
    void freshness() {
        verify(completed("A"));
        rental(Type.WITH_HISTORY, 7, NOW);
        when(time.now()).thenReturn(NOW.minusSeconds(1));
        assertThat(matchesHistory("A")).isFalse();
        when(time.now()).thenReturn(NOW.plusSeconds(600));
        assertThat(matchesHistory("A")).isTrue();
        when(time.now()).thenReturn(NOW.plusSeconds(600).plusNanos(1000));
        assertThat(matchesHistory("A")).isFalse();
        Instant midnight = OffsetDateTime.parse("2027-01-16T00:00:00+09:00").toInstant();
        rental(Type.WITH_HISTORY, 7, midnight.minusSeconds(60));
        when(time.now()).thenReturn(midnight.minusSeconds(1));
        assertThat(matchesHistory("A")).isTrue();
        when(time.now()).thenReturn(midnight);
        assertThat(matchesHistory("A")).isFalse();
        assertThat(find("A").invalidation()).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "is_switched=false,switched_at=null",
                "is_switched=false,switched_at=null,is_passed=false",
                "is_switched=false,switched_at=null,invalidated_at=rental_checked_at",
                "has_viewable_rides=false",
                "has_linked_rides=false,has_viewable_rides=false"
            })
    @DisplayName("F-TNT-12 같은 차수라도 미전환·미통과·원복·조회 기간 경과·마지막 연결 해제 후에는 이전 증빙을 쓰지 않는다")
    void changedRental(String change) {
        rental(Type.WITH_HISTORY, 7, NOW);
        verify(completed("A"));
        assertThat(matchesHistory("A")).isTrue();
        jdbc.sql("UPDATE rental_handover_check SET " + change + " WHERE tenant_id='001' AND end_applied_no=3")
                .update();
        assertThat(matchesHistory("A")).isFalse();
        assertThat(find("A").invalidation()).isNull();
    }

    @ParameterizedTest
    @EnumSource(Reason.class)
    @DisplayName("F-TNT-12 EV-INF-05 선도착 뒤 중복·DLT 재처리·다른 차수의 같은 증빙 번호로도 복원하지 않는다")
    void invalidationFirst(Reason reason) {
        assertThat(get.execute("001", 3, "A")).isEmpty();
        var first = event("EV-INF-05", invalid("A").put("reason", reason.name()));
        handler.invalidated(first, "001");
        handler.invalidated(first, "001");
        var before = find("A");
        assertThat(before.completion()).isNull();
        assertThat(before.invalidation())
                .isEqualTo(new Invalidation(
                        reason, OffsetDateTime.parse(INVALIDATED).toInstant()));
        assertThat(count("processed_event WHERE event_type='EV-INF-05'")).isOne();
        rental(Type.WITH_HISTORY, 7, NOW);
        var late = event("EV-INF-04", completed("A"));
        handler.verified(late, "001");
        jdbc.sql("DELETE FROM processed_event WHERE event_type IN ('EV-INF-04','EV-INF-05')")
                .update();
        handler.verified(late, "001");
        verify(completed("A").put("verifyRound", 8));
        invalidate(invalid("A").put("invalidatedAt", VERIFIED));
        assertThat(find("A")).isEqualTo(before);
        assertThat(matchesHistory("A")).isFalse();
        assertThat(count("gateway_evidence")).isOne();
    }

    @Test
    @DisplayName("F-TNT-12 EV-INF-05 선도착 기록은 Flyway 재실행과 새 DB 연결 뒤에도 남는다")
    void persistedInvalidation(@Autowired Flyway flyway) {
        invalidate(invalid("A"));
        flyway.migrate();
        var reopened = JdbcClient.create(flyway.getConfiguration().getDataSource());
        assertThat(reopened.sql("""
                SELECT invalidation_reason FROM central_tenant.gateway_evidence
                WHERE evidence_id='A' AND verified_at IS NULL AND invalidated_at IS NOT NULL
                """).query(String.class).single()).isEqualTo("HISTORY_ACCESS_CHANGED");
        verify(completed("A"));
        assertThat(find("A").completion()).isNull();
    }

    @Test
    @DisplayName("F-TNT-12 EV-INF-04 중단 이력이 없거나 배포 완료와 모순되면 별도 미배포 근거가 있어도 보류한다")
    void contradictoryDeployment() {
        verify(completedFor("N", Type.NEVER_DEPLOYED, 409, "RNT_DETAIL_NOT_SWITCHED"));
        var basis = new Basis("001", 3, Type.NEVER_DEPLOYED, null, "dep");
        var seen = observation(new Key("001", 3, "N", null), 409, "RNT_DETAIL_NOT_SWITCHED");
        jdbc.sql("UPDATE infrastructure_job SET status='FAILED',checked_at=now(),failure_reason='실패'")
                .update();
        jdbc.sql("UPDATE deployment_cancel_request SET result='ALREADY_COMPLETED',checked_at=now()")
                .update();
        assertThat(find("N").matches(basis, seen)).isFalse();
        jdbc.sql("DELETE FROM deployment_cancel_request").update();
        assertThat(find("N").matches(basis, seen)).isFalse();
        jdbc.sql("UPDATE infrastructure_job SET cancel_requested_at=NULL").update();
        assertThat(find("N").matches(basis, seen)).isTrue();
        jdbc.sql("""
                INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at,checked_at)
                VALUES ('previous','001','DEPLOY','COMPLETED',now(),now())
                """).update();
        assertThat(find("N").matches(basis, seen)).isFalse();
    }

    @Test
    @DisplayName("F-TNT-12 EV-INF-04·05 소수 초는 원래 정밀도로 순서를 확인하고 같은 시각의 표기는 구별하지 않는다")
    void fractionalSeconds() {
        rental(Type.WITH_HISTORY, 7, NOW);
        String timestamp = "2027-01-15T10:01:00.123456789+09:00";
        invalidate(invalid("A").put("invalidatedAt", timestamp));
        verify(completed("A"));
        assertThat(find("A").invalidation()).isNotNull();
        assertThat(find("A").completion()).isNull();
        var payload = completed("B").put("verifiedAt", timestamp);
        var pod = (ObjectNode) payload.path("gatewayResults").get(0);
        pod.put("checkedAt", "2027-01-15T10:01:00.123456790+09:00");
        assertThatThrownBy(() -> verify(payload)).isInstanceOf(UnreadableEventException.class);
        pod.put("checkedAt", "2027-01-15T10:00:00.000+09:00");
        verify(payload);
        var seen = new Observation(
                new Key("001", 3, "B", 7L),
                "obs-B",
                "v1",
                Set.of(pod("pod-1", 200, null), pod("pod-2", 200, null)),
                OffsetDateTime.parse(timestamp).toInstant());
        assertThat(find("B").matches(new Basis("001", 3, Type.WITH_HISTORY, 7L, null), seen))
                .isTrue();
    }

    @Test
    @DisplayName("F-TNT-12 EV-INF-05 미배포 무효화가 먼저 오면 차수·관측·미배포 참조가 없는 이력만 남긴다")
    void neverDeployedFirst() {
        invalidate(invalid("N").putNull("verifyRound"));
        verify(completedFor("N", Type.NEVER_DEPLOYED, 409, "RNT_DETAIL_NOT_SWITCHED"));
        assertThat(
                        count(
                                "gateway_evidence WHERE verification_type='NEVER_DEPLOYED' AND verify_round IS NULL "
                                        + "AND observation_id IS NULL AND deployment_evidence_id IS NULL AND verified_at IS NULL AND invalidated_at IS NOT NULL"))
                .isOne();
    }

    @Test
    @DisplayName("D-TNT-60 같은 차수의 새 증빙은 이전 무효화와 분리하고 기존 작업과 요청 수를 유지한다")
    void replacement() {
        rental(Type.WITH_HISTORY, 7, NOW);
        jdbc.sql(
                        "INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at) VALUES ('tear','001','TEARDOWN','WAITING',now())")
                .update();
        int requests = count("outbox_event WHERE event_type='EV-TNT-06'");
        var first = event("EV-INF-04", completed("A"));
        handler.verified(first, "001");
        handler.verified(first, "001");
        assertThat(count("processed_event WHERE event_type='EV-INF-04'")).isOne();
        var original = find("A");
        verify(completed("A").put("verifyRound", 8).put("observationId", "later"));
        assertThat(find("A")).isEqualTo(original);
        invalidate(invalid("A"));
        verify(completed("B"));
        invalidate(invalid("A").put("reason", "ROLLBACK"));
        verify(completed("A"));
        assertThat(find("A").invalidation().reason()).isEqualTo(Reason.HISTORY_ACCESS_CHANGED);
        assertThat(find("B")
                        .matches(
                                new Basis("001", 3, Type.WITH_HISTORY, 7L, null),
                                observation(new Key("001", 3, "B", 7L), 200, null)))
                .isTrue();
        assertThat(count("gateway_evidence")).isEqualTo(2);
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN' AND job_id='tear' AND status='WAITING'"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-06'")).isEqualTo(requests);
    }

    @Test
    @DisplayName("F-TNT-12 EV-INF-04·05 동시 완료·무효화와 중복은 증빙마다 한 건으로 수렴한다")
    void race() throws Exception {
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 8; i++) {
                String id = "A" + i;
                var start = new CyclicBarrier(4);
                var done = new ArrayList<Future<?>>();
                for (Runnable task : List.<Runnable>of(
                        () -> verify(completed(id)),
                        () -> invalidate(invalid(id)),
                        () -> invalidate(invalid(id)),
                        () -> verify(completed(id)))) {
                    done.add(pool.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        task.run();
                        return null;
                    }));
                }
                for (var result : done) result.get(30, TimeUnit.SECONDS);
                assertThat(find(id).invalidation()).isNotNull();
            }
        }
        assertThat(count("gateway_evidence")).isEqualTo(8);
    }

    @Test
    @DisplayName("F-TNT-12 EV-INF-04·05 키·봉투·본문과 실제 종료 건이 다르면 다른 증빙을 건드리지 않는다")
    void scopeMismatch() {
        verify(completed("A").put("endAppliedNo", 1));
        verify(completed("A").put("endAppliedNo", 4));
        handler.verified(event("EV-INF-04", completed("A")), "002");
        verify(completed("A").put("tenantId", "002"));
        handler.invalidated(event("EV-INF-05", invalid("A").put("tenantId", "002")), "002");
        invalidate(invalid("A").put("endAppliedNo", 4));
        assertThat(count("gateway_evidence")).isZero();
        verify(completed("A"));
        assertThat(get.execute("002", 3, "A")).isEmpty();
        assertThat(get.execute("001", 4, "A")).isEmpty();
        assertThatThrownBy(() -> handler.verified(event("EV-INF-04", completed("B")), null))
                .isInstanceOf(UnreadableEventException.class);
    }

    @Test
    @DisplayName("F-TNT-12 EV-INF-04·05 필수 키 누락과 잘못된 차수·시각·사유는 처리 기록을 남기지 않는다")
    void malformed() {
        for (String key : completed("A").propertyNames()) {
            var data = completed("A");
            data.remove(key);
            assertThatThrownBy(() -> verify(data)).isInstanceOf(UnreadableEventException.class);
        }
        for (String key : invalid("A").propertyNames()) {
            var data = invalid("A");
            data.remove(key);
            assertThatThrownBy(() -> invalidate(data)).isInstanceOf(UnreadableEventException.class);
        }
        for (var data : List.of(
                completed("A").putNull("verifyRound"),
                completed("A").put("verifyRound", 0),
                completed("A").put("endAppliedNo", 9_007_199_254_740_992L),
                completed("A").put("observationId", " "),
                completed("A").put("verificationType", "NEVER_DEPLOYED"),
                completed("A").put("deploymentEvidenceId", "x"),
                completed("A").put("verificationType", "UNKNOWN"),
                completed("A").put("verifiedAt", "2027-01-15T01:01:00Z"),
                completed("A").put("verificationType", "NEVER_DEPLOYED").putNull("verifyRound"),
                completed("A").put("verificationType", "ZERO_HISTORY"))) {
            assertThatThrownBy(() -> verify(data)).isInstanceOf(UnreadableEventException.class);
        }
        assertThatThrownBy(() -> invalidate(invalid("A").put("reason", "UNKNOWN")))
                .isInstanceOf(UnreadableEventException.class);
        assertThatThrownBy(() -> invalidate(invalid("A").put("invalidatedAt", "2027-02-30T10:00:00+09:00")))
                .isInstanceOf(UnreadableEventException.class);
        assertThat(count("gateway_evidence")).isZero();
        assertThat(count("processed_event")).isZero();
    }

    @Test
    @DisplayName("F-TNT-12 EV-INF-04 두 Pod의 아홉 필드와 시각 순서·실제 처리·독립 UID를 모두 요구한다")
    void pods() {
        var good = completed("A");
        var first = (ObjectNode) good.path("gatewayResults").get(0);
        var second = (ObjectNode) good.path("gatewayResults").get(1);
        var bad = new ArrayList<>(List.of(
                first.deepCopy().put("podUid", "pod-2"),
                first.deepCopy().put("configVersion", "v2"),
                first.deepCopy().put("podUid", "pod 1"),
                first.deepCopy().put("checkedAt", INVALIDATED),
                first.deepCopy().put("checkedAt", ""),
                first.deepCopy().put("regionalDetailStatus", 403),
                first.deepCopy().put("regionalForwardCount", 1),
                first.deepCopy().put("regionalDetailStatus", 410.0),
                first.deepCopy().put("centralDetailStatus", 404),
                first.deepCopy().put("centralRouteVerified", false),
                first.deepCopy().put("centralResponseCode", "OK"),
                first.deepCopy().put("otherTenantsPassed", false),
                first.deepCopy().put("otherTenantsPassed", "true"),
                first.deepCopy().put("extra", "unexpected")));
        for (String field : first.propertyNames()) {
            var missing = first.deepCopy();
            missing.remove(field);
            bad.add(missing);
        }
        for (var invalid : bad) {
            var data = completed("A");
            data.putArray("gatewayResults").add(invalid).add(second);
            assertThatThrownBy(() -> verify(data)).isInstanceOf(UnreadableEventException.class);
        }
        var single = completed("A");
        single.putArray("gatewayResults").add(first);
        assertThatThrownBy(() -> verify(single)).isInstanceOf(UnreadableEventException.class);
        assertThat(count("gateway_evidence")).isZero();
    }

    @Test
    @DisplayName("F-TNT-12 DB에서 완료 바꿔치기·무효화 취소·종료 외 이력 연결을 막는다")
    void constraints() {
        verify(completed("A"));
        assertThatThrownBy(() -> jdbc.sql(
                                "UPDATE gateway_evidence SET observation_id='other',invalidation_reason='ROLLBACK',invalidated_at=now()")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
        invalidate(invalid("A"));
        assertThatThrownBy(() -> jdbc.sql("UPDATE gateway_evidence SET invalidation_reason=NULL,invalidated_at=NULL")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO gateway_evidence(history_id,evidence_id,verify_round,invalidation_reason,invalidated_at)
                  SELECT history_id,'B',7,'ROLLBACK',now() FROM status_history WHERE applied_no=1
                """).update()).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("F-TNT-12 EV-INF-04·05 원본별 tenant-central 재시도 네 개와 DLT 한 개를 등록한다")
    void topics(@Autowired KafkaListenerEndpointRegistry registry) {
        for (var name : List.of("verified", "invalidated")) {
            String topic = "central.infra.gateway-routes-" + name;
            String prefix = topic + ".tenant-central.";
            assertThat(registry.getAllListenerContainers().stream()
                            .map(c -> c.getContainerProperties().getTopics())
                            .flatMap(Arrays::stream)
                            .filter(t -> t.startsWith(topic))
                            .toList())
                    .containsExactlyInAnyOrder(
                            topic,
                            prefix + "retry-1000",
                            prefix + "retry-5000",
                            prefix + "retry-30000",
                            prefix + "retry-300000",
                            prefix + "dlt");
        }
    }
}
