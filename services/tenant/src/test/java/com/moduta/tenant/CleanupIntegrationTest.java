package com.moduta.tenant;

import static com.moduta.tenant.CleanupFixture.pending;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.tenant.application.tenant.*;
import com.moduta.tenant.domain.tenant.GatewayEvidence.*;
import com.moduta.tenant.infra.client.RentalHandoverClient;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-12 정리 확인. PostgreSQL에서 실제 종료 적용부터 진행하며 증빙 테이블은 직접 채우지 않는다. */
@SpringBootTest
@IntegrationTest
@Import({TenantStatusRefreshTestConfiguration.class, CleanupFixture.class})
class CleanupIntegrationTest {
    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplyStatusReservations apply;

    @Autowired
    CheckCleanup cleanup;

    @Autowired
    CollectCleanupEvidence evidence;

    @Autowired
    CleanupFixture fixture;

    @Autowired
    RecordGatewayEvidence gateway;

    @Autowired
    VerifyTeardownObservation observations;

    @Autowired
    JsonMapper json;

    @MockitoBean
    RentalHandoverClient rental;

    @MockitoBean
    DatabaseTime clock;

    static final Instant CLEANED = Instant.parse("2025-12-18T17:00:00Z");
    static final Instant VERIFIED = Instant.parse("2025-12-19T20:00:00Z");
    static final String HISTORY = "decommission_check_history";

    @BeforeEach
    void reset() {
        fixture.calls.clear();
        fixture.change = s -> s;
    }

    private void end(String id, boolean prepared, boolean active) {
        end(id, prepared, active, 4);
    }

    private void end(String id, boolean prepared, boolean active, long latest) {
        jdbc.sql("""
            INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,
                operation_status,deployment_status,master_issuance_status,latest_status_change_no)
            VALUES (?,?,?,35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED',?)
            """).params(id, id, id, latest).update();
        jdbc.sql("""
            INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at,checked_at)
            VALUES (?,?,'DEPLOY','COMPLETED','2025-12-10 09:00+09','2025-12-10 09:30+09')
            """).params(id, id).update();
        jdbc.sql("""
            INSERT INTO operation_history(tenant_id,operation_type,actor_role,change_no,document_no,received_on)
            VALUES (?,'REGISTER','SYSTEM',1,'DOC','2025-12-10')
            """).param(id).update();
        if (prepared) jdbc.sql("""
            INSERT INTO operation_history(tenant_id,operation_type,actor_role,change_no)
            VALUES (?,'PREPARE','SYSTEM',2)
            """).param(id).update();
        if (active) {
            jdbc.sql("""
                INSERT INTO activation_request(request_id,tenant_id,request_type,status,reason,submitted_by,submitted_at,
                    is_policy_ready,pass_count,return_station_count,rentable_station_count,driver_count,migration_check,
                    handled_by,handled_at,accepted_migration_check)
                VALUES (?,?,'ACTIVATE','ACCEPTED','test','local',now(),true,1,1,1,1,'NOT_TARGET','central',now(),'NOT_TARGET')
                """).params(id, id).update();
            jdbc.sql("""
                INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,change_no,request_id)
                VALUES (?,'ACCEPT','CENTRAL_MASTER','central',3,?)
                """).params(id, id).update();
        }
        jdbc.sql("""
            INSERT INTO status_history(history_id,tenant_id,applied_no,previous_applied_no,operation_status,applied_at)
            SELECT history_id,tenant_id,change_no,nullif(change_no-1,0),
              CASE change_no WHEN 1 THEN 'REGISTERED' WHEN 2 THEN 'READY' ELSE 'ACTIVE' END,'2025-12-11 01:00+09'
            FROM operation_history WHERE tenant_id=? ORDER BY change_no
            """).param(id).update();
        jdbc.sql("""
            UPDATE tenant SET deployment_status='COMPLETED',current_deployment_job_id=tenant_id,master_issuance_status='ISSUED',
              applied_status_change_no=?,operation_status=? WHERE tenant_id=?
            """)
                .params(active ? 3 : prepared ? 2 : 1, active ? "ACTIVE" : prepared ? "READY" : "REGISTERED", id)
                .update();
        jdbc.sql("""
            INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason)
            VALUES (?,4,'ENDED','RESERVED','2025-12-18 14:00+09','central','종료')
            """).param(id).update();
        jdbc.sql("""
            INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,reservation_no,change_no,document_no,received_on)
            VALUES (?,'SCHEDULE','CENTRAL_MASTER','central',4,4,'END','2025-12-18')
            """).param(id).update();
        when(clock.now()).thenReturn(Instant.parse("2025-12-18T05:00:00Z"));
        apply.execute();
        when(clock.now()).thenReturn(CLEANED);
    }

    private int count(String from) {
        return jdbc.sql("SELECT count(*) FROM " + from).query(Integer.class).single();
    }

    private String latest(String key) {
        return jdbc.sql(
                        "SELECT status FROM decommission_check_history WHERE tenant_id='001' AND target_key=? ORDER BY check_id DESC LIMIT 1")
                .param(key)
                .query(String.class)
                .single();
    }

    private void cleaned() {
        end("001", true, true);
        cleanup.execute();
        assertThat(count("tenant WHERE tenant_id='001' AND cleanup_completed_at='2025-12-19 02:00+09'"))
                .isOne();
        when(clock.now()).thenReturn(VERIFIED);
    }

    @Test
    @DisplayName("F-TNT-12 A1 등록 취소 즉시 완료는 다시 쓰지 않고 준비 이력 없는 일반 종료는 조회를 생략한다")
    void noPreparation() {
        end("001", false, false);
        assertThat(count("tenant WHERE termination_type='CANCEL_REGISTRATION' AND ended_at=cleanup_completed_at"))
                .isOne();
        end("002", false, false);
        jdbc.sql("DELETE FROM operation_history WHERE tenant_id='002' AND operation_type='CLEANUP'")
                .update();
        jdbc.sql("UPDATE tenant SET termination_type='NORMAL',cleanup_completed_at=null WHERE tenant_id='002'")
                .update();
        cleanup.execute();
        assertThat(count("operation_history WHERE operation_type='CLEANUP' AND change_no IS NULL"))
                .isEqualTo(2);
        assertThat(count("tenant WHERE tenant_id='002' AND cleanup_completed_at>ended_at"))
                .isOne();
        assertThat(fixture.calls).isEmpty();
    }

    @Test
    @DisplayName("F-TNT-12 A2 준비만 한 경우도 세 곳을 동시에 묻고 지도 노출 번호는 유지한다")
    void readyOnly() {
        end("001", true, false);
        var calls = new CountDownLatch(3);
        fixture.change = s -> {
            calls.countDown();
            await(calls);
            return s;
        };
        cleanup.execute();
        assertThat(fixture.calls).containsExactlyInAnyOrder("rental", "field", "report");
        assertThat(count("operation_history WHERE operation_type='CLEANUP' AND change_no IS NULL"))
                .isOne();
        assertThat(count("tenant WHERE latest_status_change_no=5 AND applied_status_change_no=5"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"remainingCount\":0",
                "\"pendingScanCount\":0",
                "\"remainingTotal\":0",
                "\"pendingIntakeCount\":0",
                "\"openReportCount\":0"
            })
    @DisplayName("F-TNT-12 E1 세 곳 중 잔여 1건 또는 합계와 상세 상충이면 다음 회차로 보류한다")
    void remaining(String key) {
        end("001", true, true);
        fixture.change = s -> s.replace(key, key.replace("0", "1"));
        cleanup.execute();
        assertThat(count("tenant WHERE cleanup_completed_at IS NULL AND latest_status_change_no=5"))
                .isOne();
        fixture.change = s -> s;
        cleanup.execute();
        assertThat(count("operation_history WHERE operation_type='CLEANUP' AND change_no=6"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"isEndReflected\":false",
                "\"appliedNo\":4",
                "\"appliedNo\":null",
                "\"tenantId\":\"015\"",
                "\"remainingCount\":null"
            })
    @DisplayName("F-TNT-12 E2·E3 0건이어도 종료 미반영·번호 지연·필수 값 누락·타 지역은 보류한다")
    void invalid(String field) {
        end("001", true, true);
        fixture.change = s -> s.contains("remainingCount")
                ? s.replaceFirst(field.substring(0, field.indexOf(':')) + ":[^,]+", field)
                : s;
        cleanup.execute();
        assertThat(count("operation_history WHERE operation_type='CLEANUP'")).isZero();
    }

    private static List<String> cleanupLogs(CapturedOutput output) {
        assertThat(output.getAll())
                .doesNotContain(
                        "SYNTHETIC_",
                        "synthetic-account",
                        "synthetic-detail",
                        "X-Internal-Token",
                        "transfer-1",
                        "preserve-1",
                        "01955555-1234-7000-8000-123456789abc");
        return output.getAll()
                .lines()
                .filter(line -> line.contains("F-TNT-12 "))
                .map(line -> (line.contains("INFO") ? "INFO " : line.contains("WARN") ? "WARN " : "? ")
                        + line.substring(line.indexOf("F-TNT-12 ") + "F-TNT-12 ".length()))
                .toList();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 E1·E2 잔여·반영 대기와 사본 지연을 실제 종료 건별로 기록하고 다음 회차에 복구한다")
    void waitingLogs(CapturedOutput output) {
        end("001", true, true);
        end("002", true, false, 7);
        fixture.change = s -> {
            if (s.contains("\"001\""))
                return s.replace("\"remainingCount\":0", "\"remainingCount\":1")
                        .replace("\"pendingIntakeCount\":0", "\"pendingIntakeCount\":2");
            if (s.contains("openReportCount"))
                return s.replace("\"appliedNo\":8", "\"appliedNo\":null")
                        .replace("\"isEndReflected\":true", "\"isEndReflected\":false");
            return s.contains("remainingTotal") ? s.replace("\"appliedNo\":8", "\"appliedNo\":7") : s;
        };
        cleanup.execute();
        assertThat(count("tenant WHERE cleanup_completed_at IS NULL")).isEqualTo(2);
        fixture.change = s -> s;
        cleanup.execute();
        assertThat(count("operation_history WHERE operation_type='CLEANUP'")).isEqualTo(2);
        assertThat(cleanupLogs(output))
                .containsExactlyInAnyOrder(
                        "INFO tenantId=001 endAppliedNo=5 task=RENTAL reason=REMAINING",
                        "INFO tenantId=001 endAppliedNo=5 task=REPORT reason=REMAINING",
                        "INFO tenantId=002 endAppliedNo=8 task=FIELD_OPS reason=APPLIED_NO_BEHIND",
                        "INFO tenantId=002 endAppliedNo=8 task=REPORT reason=END_NOT_REFLECTED");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 E3 필수 값 누락·호출 실패·내부 오류를 구분하고 예외와 응답 원문은 남기지 않는다")
    void failureLogs(CapturedOutput output) {
        end("001", true, true);
        end("002", true, false);
        fixture.change = s -> {
            if (!s.contains("\"001\"")) return s;
            if (s.contains("openReportCount")) throw new IllegalStateException("SYNTHETIC_CALL X-Internal-Token");
            return s.replace("\"remainingCount\":0", "\"remainingCount\":null")
                    .replace("\"checkedAt\":", "\"SYNTHETIC_MEMBER\":");
        };
        cleanup.execute();
        assertThat(count("tenant WHERE tenant_id='002' AND cleanup_completed_at IS NOT NULL"))
                .isOne();
        fixture.change = s -> s;
        when(clock.now())
                .thenThrow(new IllegalStateException("SYNTHETIC_CLOCK"))
                .thenReturn(CLEANED);
        cleanup.execute();
        assertThat(count("tenant WHERE tenant_id='001' AND cleanup_completed_at IS NULL"))
                .isOne();
        cleanup.execute();
        assertThat(count("operation_history WHERE operation_type='CLEANUP'")).isEqualTo(2);
        assertThat(cleanupLogs(output))
                .containsExactlyInAnyOrder(
                        "WARN tenantId=001 endAppliedNo=5 task=RENTAL reason=INVALID_RESPONSE",
                        "WARN tenantId=001 endAppliedNo=5 task=FIELD_OPS reason=INVALID_RESPONSE",
                        "WARN tenantId=001 endAppliedNo=5 task=REPORT reason=CALL_FAILED",
                        "WARN tenantId=001 endAppliedNo=5 task=CLEANUP reason=INTERNAL_ERROR");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 D-TNT-51 양쪽 마감과 수동 근거의 실패 위치만 남기고 최신 실패를 다음 회차에 복구한다")
    void evidenceLogs(CapturedOutput output) {
        cleaned();
        evidence.execute(null);
        fixture.change = s -> {
            if (s.contains("noResponseDays")) throw new IllegalArgumentException("SYNTHETIC_MILEAGE");
            return s.replace("2025-12-19\"", "2025-12-18\"")
                    .replace("transfer-1", "SYNTHETIC_HANDOVER!")
                    .replace("preserve-1", "SYNTHETIC_PRESERVE!");
        };
        evidence.execute(null);
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isZero();
        assertThat(count(HISTORY + " WHERE status='FAIL'")).isEqualTo(4);
        fixture.change = s -> s;
        evidence.execute(null);
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isOne();
        assertThat(cleanupLogs(output))
                .containsExactlyInAnyOrder(
                        "WARN tenantId=001 endAppliedNo=5 task=MILEAGE_CUTOFF reason=CALL_FAILED",
                        "WARN tenantId=001 endAppliedNo=5 task=STATISTICS_CUTOFF reason=MISMATCH",
                        "WARN tenantId=001 endAppliedNo=5 task=HANDOVER reason=MISMATCH",
                        "WARN tenantId=001 endAppliedNo=5 task=PRESERVE reason=MISMATCH");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 D-TNT-49 양쪽 증빙 조회와 이관 목록 오류·계정 인수 대조 실패를 구분한다")
    void migrationLogs(CapturedOutput output) {
        cleaned();
        fixture.change = s -> {
            if (s.contains("scopes")) throw new IllegalStateException("SYNTHETIC_ACCOUNT");
            return s;
        };
        evidence.execute(null);
        fixture.change = s -> {
            if (s.contains("storedResult")) throw new IllegalStateException("SYNTHETIC_ACCOUNT");
            return s.replace("\"endAppliedNo\":5", "\"endAppliedNo\":4");
        };
        evidence.execute(null);
        fixture.change = s -> s.replace("PAYMENT_HISTORY", "SYNTHETIC_UNKNOWN");
        evidence.execute(null);
        fixture.change = s -> s.replace("WAITING", "SYNTHETIC_RESULT");
        evidence.execute(null);
        assertThat(latest("ACCOUNT")).isEqualTo("FAIL");
        assertThat(cleanupLogs(output))
                .containsExactlyInAnyOrder(
                        "WARN tenantId=001 endAppliedNo=5 task=INTEGRATION reason=CALL_FAILED",
                        "WARN tenantId=001 endAppliedNo=5 task=INTEGRATION reason=MISMATCH",
                        "WARN tenantId=001 endAppliedNo=5 task=ACCOUNT reason=CALL_FAILED",
                        "WARN tenantId=001 endAppliedNo=5 task=ACCOUNT reason=CALL_FAILED",
                        "WARN tenantId=001 endAppliedNo=5 task=MIGRATION_LIST reason=INVALID_RESPONSE",
                        "WARN tenantId=001 endAppliedNo=5 task=ACCOUNT_PROOF reason=MISMATCH");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 D-TNT-51 마감 대조 중과 무응답 제외는 모두 보류하되 수준과 사유를 구분한다")
    void pendingCutoffLogs(CapturedOutput output) {
        cleaned();
        fixture.change = s -> s.replace("Completed\":true", "Completed\":false")
                .replace("COMPLETED", "ACTIVE")
                .replace("\"pendingCount\":0", "\"pendingCount\":1")
                .replace("\"2025-12-20T03:40:00+09:00\"", "null");
        evidence.execute(null);
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isZero();
        fixture.change = s -> s.replace("Completed\":true", "Completed\":false")
                .replace("COMPLETED", "NO_RESPONSE")
                .replace("\"closingDate\":\"2025-12-19\"", "\"closingDate\":null");
        evidence.execute(null);
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isZero();
        assertThat(cleanupLogs(output))
                .containsExactlyInAnyOrder(
                        "INFO tenantId=001 endAppliedNo=5 task=MILEAGE_CUTOFF reason=REMAINING",
                        "INFO tenantId=001 endAppliedNo=5 task=STATISTICS_CUTOFF reason=REMAINING",
                        "WARN tenantId=001 endAppliedNo=5 task=MILEAGE_CUTOFF reason=NO_RESPONSE",
                        "WARN tenantId=001 endAppliedNo=5 task=STATISTICS_CUTOFF reason=NO_RESPONSE");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 이관 결과 다섯 업무를 구분하고 여러 범위의 같은 실패는 회차마다 한 번만 기록한다")
    void readbackLogs(CapturedOutput output) {
        cleaned();
        fixture.change = s -> {
            if (s.contains("\"scopes\"")) {
                var root = json.readTree(s);
                for (String key : List.of("scopes", "pendingLists")) {
                    if (!root.has(key)) continue;
                    var array = (tools.jackson.databind.node.ArrayNode) root.path(key);
                    for (int i = array.size() - 1; i >= 0; i--) {
                        array.add(json.readTree(array.path(i)
                                .toString()
                                .replace("\"org\"", "\"other\"")
                                .replace("123456789abc", "123456789abd")
                                .replace("\"initial\"", "\"initial2\"")
                                .replace("\"adjust\"", "\"adjust2\"")
                                .replace("\"ride\"", "\"ride2\"")
                                .replace("\"pay\"", "\"pay2\"")));
                    }
                }
                return root.toString();
            }
            if (s.contains("requestType") || s.contains("successionRequestId") || s.contains("reflectRequestId"))
                throw new IllegalStateException("SYNTHETIC_RESULT X-Internal-Token");
            return s;
        };
        for (int round = 1; round <= 2; round++) {
            evidence.execute(null);
            assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='FAIL'"))
                    .isEqualTo(10 * round);
            var lines = cleanupLogs(output);
            assertThat(lines).hasSize(5 * round);
            for (String task : List.of(
                    "BILLING_SUCCESSION",
                    "MILEAGE_MIGRATION",
                    "MILEAGE_ADJUSTMENT",
                    "RENTAL_HISTORY",
                    "PAYMENT_HISTORY")) {
                assertThat(Collections.frequency(
                                lines, "WARN tenantId=001 endAppliedNo=5 task=" + task + " reason=CALL_FAILED"))
                        .isEqualTo(round);
            }
        }
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 E3 3초를 넘긴 지역만 보류하고 다음 지역은 처리한다")
    void timeout(CapturedOutput output) {
        end("001", true, true);
        end("002", true, false);
        var release = new CountDownLatch(1);
        fixture.change = s -> {
            if (s.contains("001") && s.contains("openReportCount")) await(release);
            return s;
        };
        try {
            cleanup.execute();
        } finally {
            release.countDown();
        }
        assertThat(cleanupLogs(output))
                .containsExactly("WARN tenantId=001 endAppliedNo=5 task=REPORT reason=NO_RESPONSE");
        assertThat(count("operation_history WHERE operation_type='CLEANUP' AND tenant_id='002'"))
                .isOne();
        assertThat(count("tenant WHERE tenant_id='001' AND cleanup_completed_at IS NULL"))
                .isOne();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private void overlap(String field, Runnable first, Runnable second, boolean failSecond) throws Exception {
        overlap(field, 1, first, second, failSecond);
    }

    private void overlap(String field, int blockAt, Runnable first, Runnable second, boolean failSecond)
            throws Exception {
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        fixture.change = s -> {
            if (s.contains(field)) {
                int call = calls.incrementAndGet();
                if (call == blockAt) {
                    blocked.countDown();
                    await(release);
                } else if (call > blockAt && failSecond) throw new IllegalStateException();
            }
            return s;
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var task = pool.submit(first);
            try {
                await(blocked);
                second.run();
            } finally {
                release.countDown();
            }
            task.get(10, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-TNT-12 A2 두 실행에서 늦은 성공은 새 실패를 덮지 않고 최초 완료와 지도 변경만 한 번 남긴다")
    void cleanupRace(boolean failure) throws Exception {
        end("001", true, true);
        int events = count("outbox_event WHERE event_type='EV-TNT-02'");
        overlap("openReportCount", cleanup::execute, cleanup::execute, failure);
        assertThat(count("operation_history WHERE operation_type='CLEANUP'")).isEqualTo(failure ? 0 : 1);
        fixture.change = s -> s;
        cleanup.execute();
        assertThat(count("operation_history WHERE operation_type='CLEANUP' AND change_no=6"))
                .isOne();
        assertThat(count("tenant WHERE applied_status_change_no=5 AND latest_status_change_no=6"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-TNT-02'")).isEqualTo(events);
    }

    @Test
    @DisplayName("F-TNT-12 응답 전에 실제 종료 건이 달라지면 정리 완료를 저장하지 않는다")
    void endChanged() throws Exception {
        end("001", true, true);
        overlap(
                "openReportCount",
                cleanup::execute,
                () -> jdbc.sql("UPDATE tenant SET applied_status_change_no=3 WHERE tenant_id='001'")
                        .update(),
                false);
        assertThat(count("tenant WHERE cleanup_completed_at IS NULL")).isOne();
        assertThat(count("operation_history WHERE operation_type='CLEANUP'")).isZero();
    }

    @Test
    @DisplayName("F-TNT-12 완료 시각이 조회 중 바뀌면 늦은 증빙으로 마감이나 인계를 확인하지 않는다")
    void completionChanged() throws Exception {
        cleaned();
        overlap(
                "noResponseDays",
                () -> evidence.execute(null),
                () -> jdbc.sql(
                                "UPDATE tenant SET cleanup_completed_at=cleanup_completed_at+interval '1 day' WHERE tenant_id='001'")
                        .update(),
                false);
        assertThat(count(HISTORY + " WHERE status='PASS'")).isZero();
        assertThat(fixture.calls).doesNotContain("integration", "account");
    }

    @Test
    @DisplayName("F-TNT-12 D-TNT-51 조회 중과 최신 실패 모두 과거 마감 통과보다 우선하며 늦은 성공을 버린다")
    void evidenceRace() throws Exception {
        cleaned();
        evidence.execute(null);
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isOne();
        overlap(
                "noResponseDays",
                () -> evidence.execute(null),
                () -> {
                    assertThat(count("tenant WHERE cutoffs_verified(tenant_id)"))
                            .isZero();
                    evidence.execute(null);
                },
                true);
        assertThat(latest("MILEAGE")).isEqualTo("FAIL");
        assertThat(latest("RENTAL")).isEqualTo("PASS");
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isZero();
        assertThat(count("tenant WHERE cleanup_completed_at='2025-12-19 02:00+09'"))
                .isOne();
    }

    @ParameterizedTest
    @CsvSource({
        "COMPLETED,NO_RESPONSE",
        "COMPLETED,ACTIVE",
        "2025-12-19,2025-12-18",
        "RENTAL,FIELD_OPS",
        "pendingCount,unavailable",
        "isCompleted,missing",
        "lastDoneDate,missing"
    })
    @DisplayName("F-TNT-12 D-TNT-51 무응답 제외·미완료·날짜 불일치·원천 누락·필수 값 누락은 보류하고 다음 회차에 복구한다")
    void cutoff(String old, String replacement) {
        cleaned();
        fixture.change = s -> s.replace(old, replacement);
        evidence.execute(null);
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isZero();
        fixture.change = s -> s;
        evidence.execute(null);
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isOne();
    }

    @Test
    @DisplayName("F-TNT-12 D-TNT-51 완료 표시와 모순되는 마감 이전 미처리 날짜가 남으면 보류한다")
    void pendingDay() {
        cleaned();
        fixture.change = s -> s.replace("\"pendingCount\":0", "\"pendingCount\":1");
        evidence.execute(null);
        assertThat(latest("MILEAGE")).isEqualTo("FAIL");
        assertThat(latest("RENTAL")).isEqualTo("FAIL");
    }

    @ParameterizedTest
    @ValueSource(strings = {"WAITING", "NONE", "CREATED", "LINKED", "HELD", "CLOSED", "REJECTED"})
    @DisplayName("F-TNT-12 D-TNT-49 인수 7종은 증빙으로만 기록하고 회원 원문과 계정 요청 번호는 저장하지 않는다")
    void accepted(String result) {
        cleaned();
        fixture.change = s -> s.replace("WAITING", result);
        evidence.execute(null);
        assertThat(latest("ACCOUNT")).isEqualTo("PASS");
        assertThat(count(HISTORY + " WHERE handover_count=1 AND guidance_count=0 AND list_version=1"))
                .isOne();
        assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='PASS'"))
                .isEqualTo(5);
        assertThat(count(HISTORY + " WHERE evidence_ref LIKE '%synthetic-%'")).isZero();
        assertThat(count(
                        HISTORY + " WHERE evidence_ref LIKE '%NONE%' AND evidence_ref LIKE '%tenantEndedUnsentCount%'"))
                .isOne();
    }

    @ParameterizedTest
    @CsvSource({
        "WAITING,UNKNOWN",
        "isVerified,missing",
        "isTakenOver,missing",
        "handoverRef,missing",
        "synthetic-account,other",
        "2025-12-19T02:00,2025-12-19T02:02",
        "listVersion,missing"
    })
    @DisplayName("F-TNT-12 계정 증빙 번호·시각·참조 불일치 또는 목록 미수신은 인수가 있어도 보류한다")
    void mismatch(String old, String replacement) {
        cleaned();
        fixture.change = s -> s.contains("storedResult") ? s.replace(old, replacement) : s;
        evidence.execute(null);
        assertThat(latest("ACCOUNT")).isEqualTo("FAIL");
    }

    @Test
    @DisplayName("F-TNT-12 조회 중 바뀐 명단은 실패로 남기고 이전 검증을 재사용하지 않는다")
    void changedList() {
        cleaned();
        var first = new AtomicBoolean(true);
        fixture.change = s -> s.contains("storedResult") && !first.getAndSet(false)
                ? s.replace("\"listVersion\":1", "\"listVersion\":2")
                : s;
        evidence.execute(null);
        assertThat(latest("SCOPES")).isEqualTo("FAIL");
        assertThat(latest("ACCOUNT")).isEqualTo("FAIL");
    }

    @Test
    @DisplayName("F-TNT-12 명시적 빈 범위와 미수신을 구분한다")
    void empty() {
        cleaned();
        fixture.change = s -> s.contains("scopes")
                ? "{\"tenantId\":\"001\",\"endAppliedNo\":5,\"scopes\":[],\"pendingLists\":[]}"
                : s;
        evidence.execute(null);
        assertThat(count(HISTORY + " WHERE target_key='SCOPES' AND evidence_ref='[5, []]' AND status='PASS'"))
                .isOne();
        fixture.change = s -> s.contains("scopes") ? "{}" : s;
        evidence.execute(null);
        assertThat(latest("SCOPES")).isEqualTo("FAIL");
    }

    @Test
    @DisplayName("F-TNT-12 실패 업무만 다시 조회하고 변경된 목록의 같은 건수 다른 요청 번호를 재검증한다")
    void retry() {
        cleaned();
        fixture.change = s -> s.replace("\"outcome\":\"NONE\"", "\"outcome\":\"BAD\"");
        evidence.execute(null);
        assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='FAIL'"))
                .isOne();
        fixture.change = s -> s;
        fixture.calls.clear();
        evidence.execute(null);
        assertThat(fixture.calls).contains("payments").doesNotContain("billing", "ADJUSTMENT", "MIGRATION", "rides");
        assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='PASS'"))
                .isEqualTo(5);
        fixture.calls.clear();
        fixture.change = s -> s.replace(
                        pending("PAYMENT_HISTORY", "pay"),
                        pending("PAYMENT_HISTORY", "another").replace("Version\":1", "Version\":2"))
                .replace(":\"pay\"", ":\"another\"");
        evidence.execute(null);
        assertThat(fixture.calls).contains("payments").doesNotContain("billing", "rides");
        assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='PASS' AND evidence_ref LIKE '%another%'"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"wrongId", "duplicate", "missing", "type", "unknown"})
    @DisplayName("F-TNT-12 이관 응답 중복·누락·추가 번호·종류·결과 코드 불일치로 해당 업무를 보류한다")
    void badResponse(String reason) {
        cleaned();
        fixture.change = s -> !s.contains("requestType")
                ? s
                : switch (reason) {
                    case "wrongId" -> s.replace("initial", "other");
                    case "duplicate" -> s.replace("}]", "},{\"requestId\":\"initial\",\"result\":\"STORED\"}]");
                    case "missing" -> s.replace("results", "missing");
                    case "type" -> s.replace("ADJUSTMENT", "MIGRATION");
                    default -> s.replace("STORED", "APPLIED");
                };
        evidence.execute(null);
        assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='FAIL'"))
                .isPositive();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 100, 101})
    @DisplayName("F-TNT-12 명시한 빈 목록은 증빙을 남기고 조회를 생략하며 101건은 100건과 1건으로 나눈다")
    void batches(int size) {
        cleaned();
        var ids =
                java.util.stream.IntStream.range(0, size).mapToObj(n -> "p" + n).toArray(String[]::new);
        fixture.change = s -> s.replace(pending("PAYMENT_HISTORY", "pay"), pending("PAYMENT_HISTORY", ids));
        evidence.execute(null);
        assertThat(Collections.frequency(fixture.calls, "payments")).isEqualTo((size + 99) / 100);
        assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='PASS'"))
                .isEqualTo(5);
        assertThat(jdbc.sql("""
            SELECT jsonb_array_length(evidence_ref::jsonb->'results') FROM decommission_check_history
            WHERE tenant_id='001' AND check_type='READBACK' AND target_key LIKE '%PAYMENT%'
            """).query(Integer.class).single()).isEqualTo(size);
    }

    @ParameterizedTest
    @ValueSource(strings = {"duplicate", "count", "operation", "missing", "wrongEnd", "unsent"})
    @DisplayName("F-TNT-12 미확정 목록과 범위의 중복·누락·건수·종료 번호 불일치는 전체 확인 실패로 남긴다")
    void invalidList(String reason) {
        cleaned();
        String key = pending("PAYMENT_HISTORY", "pay");
        fixture.change = s -> !s.contains("pendingLists")
                ? s
                : switch (reason) {
                    case "duplicate" -> s.replace(key, pending("PAYMENT_HISTORY", "pay", "pay"));
                    case "count" -> s.replace(key, key.replace("\"1\"", "\"2\""));
                    case "operation" -> s.replace("PAYMENT_HISTORY", "RENTAL_HISTORY");
                    case "missing" -> s.replace("," + key, "");
                    case "wrongEnd" -> s.replace("endAppliedNo\":5", "endAppliedNo\":4");
                    default -> s.replace("tenantEndedUnsentCount", "missing");
                };
        evidence.execute(null);
        assertThat(latest("SCOPES")).isEqualTo("FAIL");
        assertThat(fixture.calls).doesNotContain("payments", "billing", "rides");
    }

    @ParameterizedTest
    @ValueSource(strings = {"empty", "missing", "duplicate", "reverse"})
    @DisplayName("F-TNT-12 인수 0건도 안내 명단이 필요하고 인수 번호 집합은 순서와 무관하며 중복은 거절한다")
    void accountSet(String mode) {
        cleaned();
        var second = new java.util.concurrent.atomic.AtomicInteger();
        fixture.change = s -> {
            if (!s.contains("scopes")) return s;
            var root = json.readTree(s);
            var scope =
                    (tools.jackson.databind.node.ObjectNode) root.path("scopes").path(0);
            var items = (tools.jackson.databind.node.ArrayNode) scope.path("items");
            if (mode.equals("empty") || mode.equals("missing")) {
                scope.put("totalCount", "0");
                items.removeAll();
                if (mode.equals("missing")) scope.remove("guidance");
            } else {
                scope.put("totalCount", "2");
                var copy = ((tools.jackson.databind.node.ObjectNode) items.path(0)).deepCopy();
                if (mode.equals("reverse")) copy.put("accountRequestId", "second");
                if (second.incrementAndGet() > 2) items.insert(0, copy);
                else items.add(copy);
            }
            return root.toString();
        };
        evidence.execute(null);
        assertThat(latest("ACCOUNT")).isEqualTo(mode.equals("empty") || mode.equals("reverse") ? "PASS" : "FAIL");
    }

    @ParameterizedTest
    @ValueSource(strings = {"storedResult", "outcome", "pendingLists"})
    @DisplayName("F-TNT-12 계정·이관 제공자 무응답은 인수 0건이나 저장 결과 없음으로 기록하지 않는다")
    void unavailable(String key) {
        cleaned();
        fixture.change = s -> {
            if (s.contains(key)) throw new IllegalStateException();
            return s;
        };
        evidence.execute(null);
        if (key.equals("outcome"))
            assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='FAIL'"))
                    .isEqualTo(3);
        else assertThat(latest("SCOPES")).isEqualTo("FAIL");
    }

    @Test
    @DisplayName("F-TNT-12 새 안내 명단 및 결제 목록의 검증이 실패한 뒤 이전 버전으로 복귀하지 않는다")
    void regressed() {
        cleaned();
        evidence.execute(null);
        fixture.change = s -> s.replace("\"guidance\":{\"listVersion\":1", "\"guidance\":{\"listVersion\":2")
                .replace("\"isVerified\":true", "\"isVerified\":false")
                .replace(
                        pending("PAYMENT_HISTORY", "pay"),
                        pending("PAYMENT_HISTORY", "later").replace("Version\":1", "Version\":2"))
                .replace("\"NONE\"", "\"BAD\"");
        evidence.execute(null);
        assertThat(latest("ACCOUNT")).isEqualTo("FAIL");
        assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='FAIL'"))
                .isOne();
        fixture.change = s -> s.replace(
                pending("PAYMENT_HISTORY", "pay"),
                pending("PAYMENT_HISTORY", "later").replace("Version\":1", "Version\":2"));
        evidence.execute(null);
        assertThat(latest("ACCOUNT")).isEqualTo("FAIL");
        fixture.change = s -> s;
        evidence.execute(null);
        assertThat(latest("SCOPES")).isEqualTo("FAIL");
    }

    @ParameterizedTest
    @ValueSource(strings = {"account", "recheck", "payment", "reuse"})
    @DisplayName("F-TNT-12 중앙 또는 재조회에서만 본 새 판도 다음 시도에서 이전 판으로 되돌릴 수 없다")
    void versionFloor(String kind) {
        cleaned();
        if (kind.equals("reuse")) evidence.execute(null);
        var first = new AtomicBoolean(true);
        boolean guidance = kind.equals("account") || kind.equals("recheck");
        fixture.change = s -> {
            if (guidance && s.contains("storedResult") && (kind.equals("account") || !first.getAndSet(false)))
                return s.replace("Version\":1", "Version\":2");
            if (!guidance && s.contains("pendingLists") && !first.getAndSet(false))
                return s.replace(
                        pending("PAYMENT_HISTORY", "pay"),
                        pending("PAYMENT_HISTORY", "later").replace("Version\":1", "Version\":2"));
            return s;
        };
        evidence.execute(null);
        fixture.change = s -> s;
        evidence.execute(null);
        assertThat(latest(guidance ? "ACCOUNT" : "SCOPES")).isEqualTo("FAIL");
    }

    @Test
    @DisplayName("F-TNT-12 대문자로 바꾼 같은 UUIDv7 승계 요청은 별도 건으로 인정하지 않는다")
    void nonCanonicalBilling() {
        cleaned();
        String id = "01955555-1234-7000-8000-123456789abc";
        fixture.change = s -> s.replace(
                pending("BILLING_SUCCESSION", id), pending("BILLING_SUCCESSION", id, id.toUpperCase(Locale.ROOT)));
        evidence.execute(null);
        assertThat(latest("SCOPES")).isEqualTo("FAIL");
        assertThat(fixture.calls).doesNotContain("billing");
    }

    @Test
    @DisplayName("F-TNT-12 결제 목록만 조회 중 변경되면 다른 네 업무는 다시 조회하지 않는다")
    void changedPayment() {
        cleaned();
        var first = new AtomicBoolean(true);
        fixture.change = s -> s.contains("pendingLists") && !first.getAndSet(false)
                ? s.replace(
                        pending("PAYMENT_HISTORY", "pay"),
                        pending("PAYMENT_HISTORY", "another").replace("Version\":1", "Version\":2"))
                : s;
        evidence.execute(null);
        assertThat(latest("SCOPES")).isEqualTo("FAIL");
        assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='PASS'"))
                .isEqualTo(4);
        fixture.calls.clear();
        evidence.execute(null);
        assertThat(latest("SCOPES")).isEqualTo("PASS");
        assertThat(fixture.calls).contains("payments").doesNotContain("billing", "MIGRATION", "ADJUSTMENT", "rides");
    }

    @Autowired
    GetRentalHandoverCheck handover;

    @Autowired
    RefreshRentalHandover refresh;

    private static final Instant NEXT_DAY = VERIFIED.plus(Duration.ofDays(1));

    private String delayedSwitchResponse() {
        return RentalHandoverCheckTest.DATA
                .replace("endAppliedNo\":3", "endAppliedNo\":5")
                .replace("2025-12-19", "2025-12-20")
                .replace("T06:00", "T17:00");
    }

    private void prepareSwitch() {
        when(rental.current("001")).thenReturn(ApiResponse.of(json.readTree(delayedSwitchResponse())));
    }

    private boolean observe() {
        when(clock.now()).thenReturn(Instant.parse("2025-12-21T00:00:00Z"));
        var a = new Pod("a", "v1", 410, 0, true, 200, null, true, "2025-12-21T08:30:00+09:00");
        var b = new Pod("b", "v1", 410, 0, true, 200, null, true, "2025-12-21T08:30:00+09:00");
        var key = new Key("001", 5, "proof", 1L);
        var at = clock.now().minusSeconds(1200);
        gateway.execute(key, new Completion(Type.WITH_HISTORY, "obs", null, List.of(a, b), at));
        return observations
                .execute(new Observation(key, "obs", "v1", Set.of(a, b), at))
                .isPresent();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-TNT-12 D-TNT-49 전환 인지가 하루 늦어도 동일 자료의 정기 재수집 여부와 무관하게 최초 승인한다")
    void delayedSwitch(boolean recollect) {
        cleaned();
        evidence.execute(null);
        assertThat(count(HISTORY + " WHERE status='PASS'")).isEqualTo(11);
        prepareSwitch();
        when(clock.now()).thenReturn(NEXT_DAY);
        if (recollect) evidence.execute(null);
        boolean approved = observe();
        assertThat(count(HISTORY + " WHERE check_type IN ('HANDOVER','ACCOUNT_PROOF','READBACK')"
                        + " AND checked_at>'2025-12-20 17:00+09'"))
                .as("전환 후 새로 쓴 증빙 수 (최초 승인 %s)", approved)
                .isZero();
        assertThat(approved).isTrue();
    }

    @Test
    @DisplayName("F-TNT-12 전환 전 보존 조회의 일시 실패는 전환 전 재수집이 통과하면 최초 승인을 막지 않는다")
    void preservationRecoversBeforeSwitch() {
        cleaned();
        fixture.change = s -> {
            if (s.equals("preserve-1")) throw new IllegalStateException();
            return s;
        };
        evidence.execute(null);
        assertThat(count(HISTORY + " WHERE check_type='PRESERVE' AND status='FAIL'"))
                .isOne();
        fixture.change = s -> s;
        when(clock.now()).thenReturn(VERIFIED.plusSeconds(60));
        evidence.execute("001");
        assertThat(count(HISTORY
                        + " WHERE check_type='PRESERVE' AND status='PASS' AND checked_at='2025-12-20 05:01+09'"))
                .isOne();
        prepareSwitch();
        assertThat(observe()).isTrue();
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'")).isOne();
    }

    @Test
    @DisplayName("F-TNT-12 보존만 실패한 뒤 전환을 확인하면 정기·지정 실행 모두 보류하고 원복 확인 뒤 재수집한다")
    void preservationFailureBeforeSwitchDetection() {
        cleaned();
        evidence.execute(null);
        assertThat(count(HISTORY + " WHERE status='PASS'")).isEqualTo(11);
        prepareSwitch();
        when(clock.now()).thenReturn(NEXT_DAY);
        fixture.change = s -> {
            if (s.equals("preserve-1")) throw new IllegalStateException();
            return s;
        };
        evidence.execute(null);
        assertThat(count(HISTORY + " WHERE status<>'PASS'")).isOne();
        assertThat(count(HISTORY + " WHERE check_type='PRESERVE' AND status='FAIL'"))
                .isOne();
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isOne();
        assertThat(observe()).isFalse();

        fixture.change = s -> s;
        fixture.calls.clear();
        when(clock.now()).thenReturn(NEXT_DAY.plus(Duration.ofDays(1)));
        evidence.execute(null);
        evidence.execute("001");
        assertThat(fixture.calls).isEmpty();
        assertThat(jdbc.sql("""
            SELECT status FROM decommission_check_history
            WHERE tenant_id='001' AND check_type='PRESERVE' AND target_key='ALL'
            ORDER BY check_id DESC LIMIT 1
            """).query(String.class).single()).isEqualTo("FAIL");
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'")).isZero();

        var rollback = delayedSwitchResponse()
                .replace("isSwitched\":true", "isSwitched\":false")
                .replace("\"2025-12-20T17:00:00+09:00\"", "null")
                .replace("invalidatedAt\":null", "invalidatedAt\":\"2025-12-22T04:00:00+09:00\"");
        when(rental.current("001")).thenReturn(ApiResponse.of(json.readTree(rollback)));
        var updated = refresh.execute(
                handover.execute("001", 5).orElseThrow(), RefreshRentalHandover.Purpose.GATEWAY_PREPARATION);
        assertThat(updated.orElseThrow().verification().invalidatedAt()).isNotNull();
        evidence.execute(null);
        assertThat(fixture.calls).contains("preservation");
        assertThat(count(HISTORY
                        + " WHERE check_type='PRESERVE' AND status='PASS' AND checked_at='2025-12-22 05:00+09'"))
                .isOne();
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'")).isZero();
    }

    @Test
    @DisplayName("F-TNT-12 두 번째 전량 조회 중 독립 관측이 일치해도 보존 확인은 대기 상태이고 최초 승인을 보류한다")
    void observationDuringSecondRead() throws Exception {
        cleaned();
        evidence.execute(null);
        assertThat(count(HISTORY + " WHERE status='PASS'")).isEqualTo(11);
        prepareSwitch();
        when(clock.now()).thenReturn(NEXT_DAY);
        fixture.calls.clear();
        overlap(
                "pendingLists",
                2,
                () -> evidence.execute(null),
                () -> {
                    assertThat(Collections.frequency(fixture.calls, "integration"))
                            .isEqualTo(2);
                    assertThat(fixture.calls).contains("preservation");
                    assertThat(count("tenant WHERE cutoffs_verified(tenant_id)"))
                            .isOne();
                    assertThat(observe()).isFalse();
                    assertThat(count(HISTORY
                                    + " WHERE check_type='GATEWAY' AND target_key LIKE 'OBS:%' AND status='PASS'"))
                            .isOne();
                    assertThat(count(HISTORY + " WHERE status='PENDING'")).isOne();
                    assertThat(count(HISTORY + " WHERE check_type='PRESERVE' AND status='PENDING'"))
                            .isOne();
                    assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'"))
                            .isZero();
                },
                false);
        assertThat(count(HISTORY + " WHERE status='PENDING'")).isZero();
        assertThat(count(HISTORY + " WHERE check_type='PRESERVE' AND status='FAIL'"))
                .isOne();
        assertThat(count("teardown_approval")).isZero();
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    @DisplayName("F-TNT-12 D-TNT-51 양쪽 마감 실패 후 전환 기록 유무와 관계없이 다음 날 정기·지정 조회로 복구한다")
    void failedCutoffs(boolean switched, boolean targeted) {
        cleaned();
        fixture.change = s -> s.replace("COMPLETED", "ACTIVE");
        evidence.execute(null);
        assertThat(latest("MILEAGE")).isEqualTo("FAIL");
        assertThat(latest("RENTAL")).isEqualTo("FAIL");
        prepareSwitch();
        when(clock.now()).thenReturn(NEXT_DAY);
        if (switched) {
            var result = refresh.execute(
                    handover.execute("001", 5).orElseThrow(), RefreshRentalHandover.Purpose.GATEWAY_PREPARATION);
            assertThat(result.orElseThrow().verification().isSwitched()).isTrue();
        }
        fixture.calls.clear();
        fixture.change = s -> s;
        evidence.execute(targeted ? "001" : null);
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id) AND cleanup_completed_at='2025-12-19 02:00+09'"))
                .as("호출 %s, 마일리지 %s, 통계 %s", fixture.calls, latest("MILEAGE"), latest("RENTAL"))
                .isOne();
        assertThat(fixture.calls).contains("mileage", "statistics");
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'")).isZero();
        if (switched) {
            assertThat(fixture.calls).containsExactly("mileage", "statistics");
            fixture.calls.clear();
            evidence.execute(null);
            evidence.execute("001");
            assertThat(fixture.calls).isEmpty();
            assertThat(observe()).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"isCompleted", "isAllCompleted"})
    @DisplayName("F-TNT-12 D-TNT-51 이전에 양쪽 마감이 통과했어도 최신 한쪽이 실패하면 독립 관측 후에도 철거를 보류한다")
    void oneFailedCutoff(String field) {
        cleaned();
        evidence.execute(null);
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isOne();
        when(clock.now()).thenReturn(VERIFIED.plusSeconds(3600));
        fixture.change = s -> s.replace(field, "missing");
        evidence.execute(null);
        assertThat(latest("MILEAGE")).isEqualTo(field.equals("isCompleted") ? "FAIL" : "PASS");
        assertThat(latest("RENTAL")).isEqualTo(field.equals("isAllCompleted") ? "FAIL" : "PASS");
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isZero();
        prepareSwitch();
        assertThat(observe()).isFalse();
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'")).isZero();
        fixture.calls.clear();
        fixture.change = s -> s;
        when(clock.now()).thenReturn(NEXT_DAY.plus(Duration.ofDays(1)));
        evidence.execute(field.equals("isCompleted") ? "001" : null);
        assertThat(fixture.calls).containsExactly("mileage", "statistics");
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isOne();
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"account", "guidance", "payment", "missing", "invalid", "first", "manual", "scope"})
    @DisplayName("F-TNT-12 D-TNT-49 전환 인지 전 대상·명단 변경, 누락·실패 또는 최초 수집이면 전환 전 검증으로 인정하지 않는다")
    void noPreSwitchProof(String reason) {
        cleaned();
        if (!reason.equals("first")) evidence.execute(null);
        prepareSwitch();
        when(clock.now()).thenReturn(NEXT_DAY);
        fixture.change = s -> switch (reason) {
            case "account" -> s.replace("synthetic-account", "synthetic-new");
            case "manual" -> s.replace("transfer-1", "transfer-2");
            case "scope" -> s.replace("\"org\"", "\"other\"");
            case "guidance" -> s.replace("\"guidance\":{\"listVersion\":1", "\"guidance\":{\"listVersion\":2");
            case "payment" ->
                s.replace(
                        pending("PAYMENT_HISTORY", "pay"),
                        pending("PAYMENT_HISTORY", "another").replace("Version\":1", "Version\":2"));
            case "missing" -> s.replace("pendingLists", "missing");
            case "invalid" -> s.replace("\"isVerified\":true", "\"isVerified\":false");
            default -> s;
        };
        evidence.execute(null);
        if (reason.equals("missing")) assertThat(latest("SCOPES")).isEqualTo("FAIL");
        if (reason.equals("invalid")) assertThat(latest("ACCOUNT")).isEqualTo("FAIL");
        assertThat(observe()).isFalse();
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'")).isZero();
    }

    @Test
    @DisplayName("F-TNT-12 D-TNT-51 전환 후 경합에서 늦은 마감 통과는 새 실패를 덮지 않고 다음 회차에만 복구한다")
    void switchedCutoffRace() throws Exception {
        cleaned();
        fixture.change = s -> s.replace("isCompleted", "missing");
        evidence.execute(null);
        recordSwitch(true);
        when(clock.now()).thenReturn(NEXT_DAY);
        fixture.calls.clear();
        overlap("noResponseDays", () -> evidence.execute(null), () -> evidence.execute("001"), true);
        assertThat(latest("MILEAGE")).isEqualTo("FAIL");
        assertThat(latest("RENTAL")).isEqualTo("PASS");
        assertThat(count(HISTORY + " WHERE status='PENDING'")).isZero();
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isZero();
        fixture.change = s -> s;
        when(clock.now()).thenReturn(NEXT_DAY.plus(Duration.ofDays(1)));
        evidence.execute(null);
        assertThat(fixture.calls).containsOnly("mileage", "statistics");
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isOne();
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'")).isZero();
    }

    @Test
    @DisplayName("F-TNT-12 전환 후 새 마감이 통과해 최초 승인까지 끝나도 늦은 실행은 자기 시도만 실패로 닫는다")
    void lateAfterApproval() throws Exception {
        cleaned();
        fixture.change = s -> s.replace("isCompleted", "missing");
        evidence.execute(null);
        prepareSwitch();
        when(clock.now()).thenReturn(NEXT_DAY);
        var result = refresh.execute(
                handover.execute("001", 5).orElseThrow(), RefreshRentalHandover.Purpose.GATEWAY_PREPARATION);
        assertThat(result.orElseThrow().verification().isSwitched()).isTrue();
        overlap(
                "noResponseDays",
                () -> evidence.execute(null),
                () -> {
                    evidence.execute("001");
                    assertThat(observe()).isTrue();
                },
                false);
        assertThat(count(HISTORY + " WHERE status='PENDING'")).isZero();
        assertThat(count("tenant WHERE cutoffs_verified(tenant_id)")).isOne();
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'")).isOne();
    }

    @Test
    @DisplayName("F-TNT-12 D-TNT-49 비교값이 없는 구형 계정 증빙은 건수와 명단 버전이 같아도 다시 검증한다")
    void legacyAccountReference() {
        cleaned();
        evidence.execute(null);
        assertThat(jdbc.sql("""
            UPDATE decommission_check_history SET evidence_ref='API-ITG-10/API-ACC-77:' || check_id
            WHERE tenant_id='001' AND check_type='ACCOUNT_PROOF' AND status='PASS'
            """).update()).isOne();
        when(clock.now()).thenReturn(NEXT_DAY);
        evidence.execute(null);
        assertThat(count(HISTORY + " WHERE check_type='ACCOUNT_PROOF' AND status='PASS'"
                        + " AND checked_at='2025-12-21 05:00+09' AND evidence_ref LIKE '%:sha256:%'"))
                .isOne();
        prepareSwitch();
        assertThat(observe()).isFalse();
    }

    @Test
    @DisplayName("F-TNT-12 D-TNT-49 정기 대조는 계정 원문 없이 같은 근거를 유지하고 지정 실행은 전량 재검증한다")
    void explicitRecheck() {
        cleaned();
        evidence.execute(null);
        when(clock.now()).thenReturn(VERIFIED.plusSeconds(60));
        fixture.calls.clear();
        evidence.execute(null);
        assertThat(fixture.calls).contains("account", "integration", "handover").doesNotContain("payments", "rides");
        assertThat(
                        count(
                                HISTORY
                                        + " WHERE check_type='ACCOUNT_PROOF' AND evidence_ref ~ '^API-ITG-10/API-ACC-77:sha256:[a-f0-9]{64}$'"))
                .isOne();
        assertThat(count(HISTORY + " WHERE check_type IN ('HANDOVER','ACCOUNT_PROOF','READBACK')"))
                .isEqualTo(8);
        assertThat(count(HISTORY + " WHERE evidence_ref LIKE '%synthetic-%'")).isZero();
        fixture.calls.clear();
        evidence.execute("001");
        assertThat(fixture.calls).contains("payments", "rides", "billing", "MIGRATION", "ADJUSTMENT");
        assertThat(count(HISTORY + " WHERE check_type IN ('HANDOVER','ACCOUNT_PROOF','READBACK') AND status='PASS'"))
                .isEqualTo(16);
    }

    private void recordSwitch(boolean switched) {
        recordRental(1, switched, !switched);
    }

    private void recordRental(int round, boolean switched, boolean invalidated) {
        var response = RentalHandoverCheckTest.DATA
                .replace("endAppliedNo\":3", "endAppliedNo\":5")
                .replace("verifyRound\":1", "verifyRound\":" + round);
        if (!switched)
            response = response.replace("isSwitched\":true", "isSwitched\":false")
                    .replace("\"2025-12-19T06:00:00+09:00\"", "null");
        if (invalidated)
            response = response.replace("invalidatedAt\":null", "invalidatedAt\":\"2025-12-19T07:00:00+09:00\"");
        when(rental.current("001")).thenReturn(ApiResponse.of(json.readTree(response)));
        var updated = refresh.execute(
                handover.execute("001", 5).orElseThrow(), RefreshRentalHandover.Purpose.GATEWAY_PREPARATION);
        assertThat(updated.orElseThrow().verification().isSwitched()).isEqualTo(switched);
        assertThat(updated.orElseThrow().verification().verifyRound()).isEqualTo(round);
        assertThat(updated.orElseThrow().verification().invalidatedAt() != null).isEqualTo(invalidated);
    }

    @Test
    @DisplayName("F-TNT-12 이관 조회 중 전환되면 시도를 실패로 닫고 전환 원복 확인 후에만 재수집한다")
    void switchDuringReadback() throws Exception {
        cleaned();
        overlap("reflectRequestId", () -> evidence.execute(null), () -> recordSwitch(true), false);
        assertThat(latest("SCOPES")).isEqualTo("FAIL");
        assertThat(count(HISTORY + " WHERE status='PENDING'")).isZero();
        fixture.calls.clear();
        evidence.execute("001");
        assertThat(fixture.calls).isEmpty();
        recordSwitch(false);
        fixture.change = s -> s;
        evidence.execute(null);
        assertThat(latest("SCOPES")).isEqualTo("PASS");
    }

    @ParameterizedTest
    @CsvSource({
        "noResponseDays,absent",
        "reflectRequestId,absent",
        "reflectRequestId,sameRound",
        "reflectRequestId,newRound"
    })
    @DisplayName("F-TNT-12 수집 중 조회 전환과 원복이 모두 끝나도 전환 전 시작한 응답은 버리고 다음 회차에 복구한다")
    void rollbackDuringCollection(String field, String previous) throws Exception {
        cleaned();
        if (!previous.equals("absent")) recordRental(1, false, false);
        overlap(
                field,
                () -> evidence.execute(null),
                () -> {
                    recordSwitch(true);
                    recordSwitch(false);
                    if (previous.equals("newRound")) recordRental(2, false, false);
                },
                false);
        assertThat(latest("SCOPES")).isEqualTo("FAIL");
        assertThat(count(HISTORY + " WHERE status='PENDING'")).isZero();
        assertThat(count(HISTORY + " WHERE check_type IN ('ACCOUNT_PROOF','READBACK') AND status='PASS'"))
                .isZero();
        fixture.change = s -> s;
        evidence.execute(null);
        assertThat(latest("SCOPES")).isEqualTo("PASS");
        assertThat(latest("ACCOUNT")).isEqualTo("PASS");
        assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='PASS'"))
                .isEqualTo(5);
    }

    @Test
    @DisplayName("F-TNT-12 두 실행에서 뒤늦은 이관 성공은 새 실패를 덮지 않고 다음 회차에 실패 업무만 복구한다")
    void lateReadback() throws Exception {
        cleaned();
        overlap("\"outcome\":\"NONE\"", () -> evidence.execute(null), () -> evidence.execute("001"), true);
        assertThat(count(HISTORY + " WHERE check_type='READBACK' AND target_key LIKE '%PAYMENT%' AND status='PASS'"))
                .isZero();
        assertThat(count(HISTORY + " WHERE status='PENDING'")).isZero();
        fixture.calls.clear();
        fixture.change = s -> s;
        evidence.execute(null);
        assertThat(fixture.calls).contains("payments").doesNotContain("billing", "rides", "ADJUSTMENT", "MIGRATION");
        assertThat(count(HISTORY + " WHERE check_type='READBACK' AND status='PASS'"))
                .isEqualTo(5);
    }

    @Test
    @DisplayName("F-TNT-12 인계·보존 수동 근거가 다른 종료 번호이거나 미검증이면 보류한다")
    void manual() {
        cleaned();
        fixture.invalidProof = true;
        try {
            evidence.execute(null);
        } finally {
            fixture.invalidProof = false;
        }
        assertThat(count(HISTORY + " WHERE target_key='ALL' AND status='FAIL'")).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-TNT-12 #826 모의 증빙만 수집한 종료 건의 승인 선행 조건 충족과 보류")
    void prerequisites(boolean complete) {
        cleaned();
        if (!complete) fixture.change = s -> s.replace("pendingLists", "missing");
        evidence.execute(null);
        assertThat(count("infrastructure_job WHERE job_type='TEARDOWN'")).isZero();
        var now = Instant.parse("2027-01-15T02:00:00Z");
        when(clock.now()).thenReturn(now);
        when(rental.current("001"))
                .thenReturn(ApiResponse.of(json.readTree(RentalHandoverCheckTest.DATA
                        .replace("endAppliedNo\":3", "endAppliedNo\":5")
                        .replace("2025-12-19", "2025-12-20"))));
        var a = new Pod("a", "v1", 410, 0, true, 200, null, true, "2027-01-15T10:00:00+09:00");
        var b = new Pod("b", "v1", 410, 0, true, 200, null, true, "2027-01-15T10:00:00+09:00");
        var key = new Key("001", 5, "proof", 1L);
        var at = now.minusSeconds(1200);
        gateway.execute(key, new Completion(Type.WITH_HISTORY, "obs", null, List.of(a, b), at));
        var job = observations.execute(new Observation(key, "obs", "v1", Set.of(a, b), at));
        assertThat(job.isPresent()).isEqualTo(complete);
        fixture.calls.clear();
        evidence.execute(null);
        evidence.execute("001");
        assertThat(fixture.calls).isEmpty();
    }
}
