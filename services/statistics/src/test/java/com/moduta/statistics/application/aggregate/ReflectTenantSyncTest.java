package com.moduta.statistics.application.aggregate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.statistics.application.aggregate.dto.ReflectTenantCreatedCommand;
import com.moduta.statistics.application.aggregate.dto.ReflectTenantInfoChangedCommand;
import com.moduta.statistics.application.aggregate.dto.ReflectTenantStatusChangedCommand;
import com.moduta.statistics.application.port.TenantHistoryPort;
import com.moduta.statistics.application.port.TenantHistoryPort.TenantHistoryItem;
import com.moduta.statistics.application.port.TenantHistoryPort.TenantHistoryPage;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@IntegrationTest
@SpringBootTest
class ReflectTenantSyncTest {

    @Autowired
    ReflectTenantCreated reflectTenantCreated;

    @Autowired
    ReflectTenantStatusChanged reflectTenantStatusChanged;

    @Autowired
    ReflectTenantInfoChanged reflectTenantInfoChanged;

    @MockitoBean
    TenantHistoryPort tenantHistoryPort;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-STT-03 2~4단계: 생성→준비→활성→중지→재개→종료 전이에서 활성 기간과 첫 활성일·목록 포함을 정확히 관리한다")
    void tracksLifecycleAndActivePeriods() {
        reflectTenantCreated.execute(ReflectTenantCreatedCommand.builder()
                .tenantId("001")
                .tenantName("서울시")
                .infoChangeNo(1)
                .operationStatus(TenantStatus.REGISTERED)
                .appliedNo(1)
                .latestChangeNo(1)
                .appliedAt(Instant.parse("2026-12-01T00:00:00Z"))
                .build());

        assertThat(jdbc.sql("SELECT is_listed FROM tenant_snapshot WHERE tenant_id = '001'")
                        .query(Boolean.class)
                        .single())
                .isFalse();

        // READY (appliedNo=2)
        reflectTenantStatusChanged.execute(applyCmd("001", 2, 1, TenantStatus.READY, "2026-12-02T01:00:00Z"));
        // ACTIVE (appliedNo=3, KST 2026-12-05)
        reflectTenantStatusChanged.execute(applyCmd("001", 3, 2, TenantStatus.ACTIVE, "2026-12-05T01:00:00Z"));
        // SCHEDULE PAUSED (changeNo=4, appliedNo=3) — 현재 상태·활성 기간 미변경
        reflectTenantStatusChanged.execute(ReflectTenantStatusChangedCommand.builder()
                .tenantId("001")
                .changeType("SCHEDULE")
                .changeNo(4)
                .appliedNo(3)
                .operationStatus(TenantStatus.ACTIVE)
                .appliedAt(Instant.parse("2026-12-05T01:00:00Z"))
                .reservationNo(4L)
                .scheduledStatus(TenantStatus.PAUSED)
                .scheduledAt(Instant.parse("2026-12-10T01:00:00Z"))
                .build());
        // PAUSED APPLY (appliedNo=5, prev=3, KST 2026-12-10)
        reflectTenantStatusChanged.execute(applyCmd("001", 5, 3, TenantStatus.PAUSED, "2026-12-10T01:00:00Z"));
        // ACTIVE 재개 (appliedNo=6, prev=5, KST 2026-12-12)
        reflectTenantStatusChanged.execute(applyCmd("001", 6, 5, TenantStatus.ACTIVE, "2026-12-12T01:00:00Z"));
        // 같은 ACTIVE 재통지(appliedNo=7, prev=6) — 열린 구간 중복 개설 금지
        reflectTenantStatusChanged.execute(applyCmd("001", 7, 6, TenantStatus.ACTIVE, "2026-12-13T01:00:00Z"));
        // ENDED (appliedNo=8, prev=7, KST 2026-12-15) — 목록 포함 유지
        reflectTenantStatusChanged.execute(applyCmd("001", 8, 7, TenantStatus.ENDED, "2026-12-15T01:00:00Z"));

        // 이름 변경(infoChangeNo=2 반영, 구버전 infoChangeNo=1 무시)
        reflectTenantInfoChanged.execute(ReflectTenantInfoChangedCommand.builder()
                .tenantId("001")
                .tenantName("서울특별시")
                .infoChangeNo(2)
                .build());
        reflectTenantInfoChanged.execute(ReflectTenantInfoChangedCommand.builder()
                .tenantId("001")
                .tenantName("옛이름")
                .infoChangeNo(1)
                .build());

        verifyNoInteractions(tenantHistoryPort);

        var snapshot = jdbc.sql("""
                SELECT tenant_name, current_status, applied_no, history_confirmed_no, is_listed, first_active_date
                  FROM tenant_snapshot
                 WHERE tenant_id = '001'
                """)
                .query((rs, n) -> List.of(
                        rs.getString("tenant_name"),
                        rs.getString("current_status"),
                        rs.getLong("applied_no"),
                        rs.getLong("history_confirmed_no"),
                        rs.getBoolean("is_listed"),
                        rs.getDate("first_active_date").toLocalDate()))
                .single();
        assertThat(snapshot).containsExactly("서울특별시", "ENDED", 8L, 8L, true, LocalDate.of(2026, 12, 5));

        List<String> periods = jdbc.sql("""
                SELECT start_date || '~' || COALESCE(end_date::text, 'OPEN') || ':' || opened_applied_no || '->' || COALESCE(closed_applied_no::text, 'NULL')
                  FROM tenant_active_period
                 WHERE tenant_id = '001'
                 ORDER BY period_id ASC
                """).query(String.class).list();
        assertThat(periods).containsExactly("2026-12-05~2026-12-10:3->5", "2026-12-12~2026-12-15:6->8");
    }

    @Test
    @DisplayName("F-STT-03 E2 생성보다 먼저 온 상태·정보 변경으로 사본을 만들고, 이력 공백 시 API-TNT-31로 복구하며 뒤늦은 생성이 덮어쓰지 않는다")
    void recoversMissingHistoryWhenStatusArrivesBeforeCreated() {
        when(tenantHistoryPort.fetchStatusHistories("002", 0L))
                .thenReturn(Optional.of(new TenantHistoryPage(
                        List.of(
                                new TenantHistoryItem(
                                        1L, null, TenantStatus.REGISTERED, Instant.parse("2026-12-01T00:00:00Z")),
                                new TenantHistoryItem(
                                        2L, 1L, TenantStatus.READY, Instant.parse("2026-12-02T00:00:00Z")),
                                new TenantHistoryItem(
                                        3L, 2L, TenantStatus.ACTIVE, Instant.parse("2026-12-03T01:00:00Z"))),
                        true,
                        null)));

        // EV-TNT-03 선도착(이름만 먼저)
        reflectTenantInfoChanged.execute(ReflectTenantInfoChangedCommand.builder()
                .tenantId("002")
                .tenantName("대전광역시")
                .infoChangeNo(2)
                .build());

        // EV-TNT-02 APPLY(appliedNo=3, prev=2) 선도착 -> 이력 공백으로 API-TNT-31 호출
        reflectTenantStatusChanged.execute(applyCmd("002", 3, 2, TenantStatus.ACTIVE, "2026-12-03T01:00:00Z"));
        verify(tenantHistoryPort).fetchStatusHistories("002", 0L);

        // 뒤늦은 EV-TNT-01 도착 -> 최신 이름·상태를 덮어쓰지 않음
        reflectTenantCreated.execute(ReflectTenantCreatedCommand.builder()
                .tenantId("002")
                .tenantName("대전시")
                .infoChangeNo(1)
                .operationStatus(TenantStatus.REGISTERED)
                .appliedNo(1)
                .latestChangeNo(1)
                .appliedAt(Instant.parse("2026-12-01T00:00:00Z"))
                .build());

        assertThat(jdbc.sql("SELECT tenant_name FROM tenant_snapshot WHERE tenant_id = '002'")
                        .query(String.class)
                        .single())
                .isEqualTo("대전광역시");
        assertThat(jdbc.sql("SELECT current_status FROM tenant_snapshot WHERE tenant_id = '002'")
                        .query(String.class)
                        .single())
                .isEqualTo("ACTIVE");
        assertThat(jdbc.sql("SELECT history_confirmed_no FROM tenant_snapshot WHERE tenant_id = '002'")
                        .query(Long.class)
                        .single())
                .isEqualTo(3L);
        assertThat(jdbc.sql("SELECT first_active_date FROM tenant_snapshot WHERE tenant_id = '002'")
                        .query(LocalDate.class)
                        .single())
                .isEqualTo(LocalDate.of(2026, 12, 3));
    }

    @Test
    @DisplayName("F-STT-03 3단계: SCHEDULE 선도착·늦은 APPLY 역전·API-TNT-31 불완전 응답(isComplete=false)을 안전하게 처리한다")
    void handlesOutOfOrderScheduleAndIncompleteHistoryLookup() {
        // 사본 없는 상태에서 SCHEDULE 선도착(ck_tenant_status·ck_tenant_schedule 충족)
        reflectTenantStatusChanged.execute(ReflectTenantStatusChangedCommand.builder()
                .tenantId("003")
                .changeType("SCHEDULE")
                .changeNo(5)
                .appliedNo(2)
                .operationStatus(TenantStatus.READY)
                .appliedAt(Instant.parse("2026-12-02T00:00:00Z"))
                .reservationNo(5L)
                .scheduledStatus(TenantStatus.PAUSED)
                .scheduledAt(Instant.parse("2026-12-10T00:00:00Z"))
                .build());

        // API-TNT-31이 isComplete=false(incompleteAfterAppliedNo=2) 반환 -> 2까지만 저장·확인하고 3(경계 초과)은 저장하지 않는다
        when(tenantHistoryPort.fetchStatusHistories("003", 0L))
                .thenReturn(Optional.of(new TenantHistoryPage(
                        List.of(
                                new TenantHistoryItem(
                                        1L, null, TenantStatus.REGISTERED, Instant.parse("2026-12-01T00:00:00Z")),
                                new TenantHistoryItem(
                                        2L, 1L, TenantStatus.READY, Instant.parse("2026-12-02T00:00:00Z")),
                                new TenantHistoryItem(
                                        3L, 2L, TenantStatus.ACTIVE, Instant.parse("2026-12-03T01:00:00Z"))),
                        false,
                        2L)));

        // 더 최신 예정(changeNo=5) 뒤에 늦게 온 APPLY(changeNo=4, appliedNo=4, prev=3)
        reflectTenantStatusChanged.execute(applyCmd("003", 4, 3, TenantStatus.ACTIVE, "2026-12-04T01:00:00Z"));

        // 현재 상태는 ACTIVE(appliedNo=4)로 갱신되되, 최신 예정(changeNo=5, reservationNo=5)은 유지되고, 확인 번호는 2에 머뭄
        assertThat(jdbc.sql("SELECT current_status FROM tenant_snapshot WHERE tenant_id = '003'")
                        .query(String.class)
                        .single())
                .isEqualTo("ACTIVE");
        assertThat(jdbc.sql("SELECT latest_change_no FROM tenant_snapshot WHERE tenant_id = '003'")
                        .query(Long.class)
                        .single())
                .isEqualTo(5L);
        assertThat(jdbc.sql("SELECT reservation_no FROM tenant_snapshot WHERE tenant_id = '003'")
                        .query(Long.class)
                        .single())
                .isEqualTo(5L);
        assertThat(jdbc.sql("SELECT history_confirmed_no FROM tenant_snapshot WHERE tenant_id = '003'")
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM tenant_active_period WHERE tenant_id = '003'")
                        .query(Integer.class)
                        .single())
                .isZero();
        // 불완전 경계(2) 이후 미검증 항목(3)은 tenant_status_history에 저장되지 않아 후속 APPLY(6, prev=4)가 와도 2를 넘기지 않는다
        when(tenantHistoryPort.fetchStatusHistories("003", 2L)).thenReturn(Optional.empty());
        reflectTenantStatusChanged.execute(applyCmd("003", 6, 4, TenantStatus.PAUSED, "2026-12-11T01:00:00Z"));
        assertThat(jdbc.sql("SELECT current_status FROM tenant_snapshot WHERE tenant_id = '003'")
                        .query(String.class)
                        .single())
                .isEqualTo("PAUSED");
        assertThat(jdbc.sql("SELECT history_confirmed_no FROM tenant_snapshot WHERE tenant_id = '003'")
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM tenant_active_period WHERE tenant_id = '003'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-STT-03 3단계: REPLACE·CANCEL은 예정만 교체·삭제하고, API-TNT-31 응답 실패 시 확인 번호를 유지한다")
    void replacesAndCancelsReservationAndKeepsConfirmedNoWhenLookupFails() {
        reflectTenantCreated.execute(ReflectTenantCreatedCommand.builder()
                .tenantId("005")
                .tenantName("광주시")
                .infoChangeNo(1)
                .operationStatus(TenantStatus.REGISTERED)
                .appliedNo(1)
                .latestChangeNo(1)
                .appliedAt(Instant.parse("2026-12-01T00:00:00Z"))
                .build());

        // SCHEDULE(2) -> REPLACE(3) -> CANCEL(4): 현재 상태 REGISTERED 유지, 예정 교체 후 삭제
        reflectTenantStatusChanged.execute(ReflectTenantStatusChangedCommand.builder()
                .tenantId("005")
                .changeType("SCHEDULE")
                .changeNo(2)
                .appliedNo(1)
                .operationStatus(TenantStatus.REGISTERED)
                .appliedAt(Instant.parse("2026-12-01T00:00:00Z"))
                .reservationNo(2L)
                .scheduledStatus(TenantStatus.PAUSED)
                .scheduledAt(Instant.parse("2026-12-10T00:00:00Z"))
                .build());
        reflectTenantStatusChanged.execute(ReflectTenantStatusChangedCommand.builder()
                .tenantId("005")
                .changeType("REPLACE")
                .changeNo(3)
                .appliedNo(1)
                .operationStatus(TenantStatus.REGISTERED)
                .appliedAt(Instant.parse("2026-12-01T00:00:00Z"))
                .reservationNo(3L)
                .scheduledStatus(TenantStatus.ENDED)
                .scheduledAt(Instant.parse("2026-12-20T00:00:00Z"))
                .build());
        assertThat(jdbc.sql("SELECT scheduled_status FROM tenant_snapshot WHERE tenant_id = '005'")
                        .query(String.class)
                        .single())
                .isEqualTo("ENDED");

        reflectTenantStatusChanged.execute(ReflectTenantStatusChangedCommand.builder()
                .tenantId("005")
                .changeType("CANCEL")
                .changeNo(4)
                .appliedNo(1)
                .operationStatus(TenantStatus.REGISTERED)
                .appliedAt(Instant.parse("2026-12-01T00:00:00Z"))
                .build());
        assertThat(jdbc.sql("SELECT reservation_no IS NULL FROM tenant_snapshot WHERE tenant_id = '005'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("SELECT latest_change_no FROM tenant_snapshot WHERE tenant_id = '005'")
                        .query(Long.class)
                        .single())
                .isEqualTo(4L);

        // 공백 APPLY(6, prev=5) + API-TNT-31 실패(empty) -> 예외 없이 현재 상태만 ACTIVE(6) 갱신하고 확인 번호(1) 유지
        when(tenantHistoryPort.fetchStatusHistories("005", 1L)).thenReturn(Optional.empty());
        reflectTenantStatusChanged.execute(applyCmd("005", 6, 5, TenantStatus.ACTIVE, "2026-12-05T01:00:00Z"));
        verify(tenantHistoryPort).fetchStatusHistories("005", 1L);

        assertThat(jdbc.sql("SELECT current_status FROM tenant_snapshot WHERE tenant_id = '005'")
                        .query(String.class)
                        .single())
                .isEqualTo("ACTIVE");
        assertThat(jdbc.sql("SELECT applied_no FROM tenant_snapshot WHERE tenant_id = '005'")
                        .query(Long.class)
                        .single())
                .isEqualTo(6L);
        assertThat(jdbc.sql("SELECT history_confirmed_no FROM tenant_snapshot WHERE tenant_id = '005'")
                        .query(Long.class)
                        .single())
                .isEqualTo(1L);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM tenant_active_period WHERE tenant_id = '005'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("D-STT-13 두 pod가 같은 ACTIVE 적용 확정을 동시에 처리해도 활성 기간은 1개만 열린다")
    void concurrentApplyOpensSingleActivePeriod() {
        reflectTenantCreated.execute(ReflectTenantCreatedCommand.builder()
                .tenantId("004")
                .tenantName("부산광역시")
                .infoChangeNo(1)
                .operationStatus(TenantStatus.REGISTERED)
                .appliedNo(1)
                .latestChangeNo(1)
                .appliedAt(Instant.parse("2026-12-01T00:00:00Z"))
                .build());

        ReflectTenantStatusChangedCommand activate = applyCmd("004", 2, 1, TenantStatus.ACTIVE, "2026-12-05T01:00:00Z");

        List<Outcome<Void>> outcomes = ConcurrentCalls.twice(() -> {
            reflectTenantStatusChanged.execute(activate);
            return null;
        });

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM tenant_active_period WHERE tenant_id = '004'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("SELECT history_confirmed_no FROM tenant_snapshot WHERE tenant_id = '004'")
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);
    }

    @Test
    @DisplayName("F-STT-03 3단계: PAUSED 이후 늦게 도착한 ACTIVE 이벤트도 현재 상태를 되돌리지 않고 목록 포함(is_listed)을 켠다")
    void marksListedWhenLateActiveArrivesAfterHigherAppliedStatus() {
        when(tenantHistoryPort.fetchStatusHistories("006", 0L)).thenReturn(Optional.empty());

        // PAUSED(appliedNo=4)가 먼저 도착 -> current_status=PAUSED, is_listed=false
        reflectTenantStatusChanged.execute(applyCmd("006", 4, 3, TenantStatus.PAUSED, "2026-12-10T01:00:00Z"));
        assertThat(jdbc.sql("SELECT is_listed FROM tenant_snapshot WHERE tenant_id = '006'")
                        .query(Boolean.class)
                        .single())
                .isFalse();

        // 뒤늦게 ACTIVE(appliedNo=3) 도착 -> 현재 상태(PAUSED, 4)는 유지하면서 is_listed=true 반영
        reflectTenantStatusChanged.execute(applyCmd("006", 3, 2, TenantStatus.ACTIVE, "2026-12-05T01:00:00Z"));

        assertThat(jdbc.sql("SELECT current_status FROM tenant_snapshot WHERE tenant_id = '006'")
                        .query(String.class)
                        .single())
                .isEqualTo("PAUSED");
        assertThat(jdbc.sql("SELECT applied_no FROM tenant_snapshot WHERE tenant_id = '006'")
                        .query(Long.class)
                        .single())
                .isEqualTo(4L);
        assertThat(jdbc.sql("SELECT is_listed FROM tenant_snapshot WHERE tenant_id = '006'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    private static ReflectTenantStatusChangedCommand applyCmd(
            String tenantId, long appliedNo, long prevAppliedNo, TenantStatus status, String isoInstant) {
        return ReflectTenantStatusChangedCommand.builder()
                .tenantId(tenantId)
                .changeType("APPLY")
                .changeNo(appliedNo)
                .appliedNo(appliedNo)
                .previousAppliedNo(prevAppliedNo)
                .operationStatus(status)
                .appliedAt(Instant.parse(isoInstant))
                .build();
    }
}
