package com.moduta.report.application.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.report.application.port.TenantPort;
import com.moduta.report.application.port.TenantPort.TenantStatusSnapshot;
import com.moduta.report.domain.copy.TenantSnapshot;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.infra.event.consume.TenantStatusChangedHandler;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class TenantSyncAndCleanupIntegrationTest {

    private static final String CLEANUP_URL = "/internal/report/cleanup-checks";
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final Instant T0 = Instant.parse("2026-12-24T05:00:00Z");
    private static final String CITIZEN_1 = "0193d4e7-1da0-7fa4-a501-000000000011";

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    TenantStatusChangedHandler handler;

    @Autowired
    ReconcileTenantSnapshot reconcileTenantSnapshot;

    @Autowired
    TenantSnapshotRepository tenantSnapshotRepository;

    @Autowired
    ReportRepository reportRepository;

    @MockitoBean
    TenantPort tenantPort;

    private static TrustedRequests fromTenant() {
        return TrustedRequests.fromService(ServiceModule.TENANT).tenant(TestNumbers.SEOUL);
    }

    @Test
    @DisplayName("F-RPT-08 EV-TNT-02 APPLY·SCHEDULE·REPLACE·CANCEL·지연 APPLY·중복·역순과 2-pod 동시 수신을 명세대로 반영한다")
    void appliesTenantEventsIdempotentlyAndHandlesScheduleOnlyWithoutChangingCurrentStatus() throws Exception {
        // 0) 초기 사본이 없을 때 SCHEDULE이 먼저 오면 API-TNT-29 보정 호출로 사본을 채운다
        when(tenantPort.fetchStatus("001"))
                .thenReturn(Optional.of(
                        new TenantStatusSnapshot(TenantStatus.ACTIVE, 2L, T0.minusSeconds(60), 2L, null, null, null)));
        ObjectNode earlySchedule = json.createObjectNode()
                .put("tenantId", "001")
                .put("changeType", "SCHEDULE")
                .put("changeNo", 2)
                .put("appliedNo", 2)
                .put("operationStatus", "ACTIVE")
                .put("appliedAt", T0.minusSeconds(60).atOffset(KST).toString());
        earlySchedule
                .putObject("reservation")
                .put("reservationNo", 2)
                .put("targetStatus", "PAUSED")
                .put("effectiveAt", T0.plusSeconds(1800).atOffset(KST).toString());
        handler.onTenantStatusChanged(
                new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, T0.atOffset(KST), "001", earlySchedule));
        verify(tenantPort).fetchStatus("001");
        assertThat(tenantSnapshotRepository.findSingleton().orElseThrow().getAppliedNo())
                .isEqualTo(2L);

        // 1) APPLY (ACTIVE, appliedNo=3, changeNo=3, 부가 필드 포함) — 2 pod 동시 수신
        ObjectNode applyActive = json.createObjectNode()
                .put("tenantId", "001")
                .put("changeType", "APPLY")
                .put("changeNo", 3)
                .put("appliedNo", 3)
                .put("previousAppliedNo", 2)
                .put("operationStatus", "ACTIVE")
                .put("appliedAt", T0.atOffset(KST).toString())
                .putNull("terminationType")
                .putNull("endedAt")
                .putNull("closedReservationNo");
        applyActive.putArray("flags");
        EventEnvelope event1 =
                new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, T0.atOffset(KST), "001", applyActive);

        var outcomes = ConcurrentCalls.twice(() -> {
            handler.onTenantStatusChanged(event1);
            return true;
        });
        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());

        TenantSnapshot s1 = tenantSnapshotRepository.findSingleton().orElseThrow();
        assertThat(s1.getCurrentStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(s1.getAppliedNo()).isEqualTo(3L);
        assertThat(s1.getLatestChangeNo()).isEqualTo(3L);

        // 2) SCHEDULE (ENDED 예정, changeNo=5) → current_status는 ACTIVE 유지, 예정만 저장
        ObjectNode scheduleEnd = json.createObjectNode()
                .put("tenantId", "001")
                .put("changeType", "SCHEDULE")
                .put("changeNo", 5)
                .put("appliedNo", 3)
                .put("operationStatus", "ACTIVE")
                .put("appliedAt", T0.atOffset(KST).toString());
        scheduleEnd
                .putObject("reservation")
                .put("reservationNo", 5)
                .put("targetStatus", "ENDED")
                .put("effectiveAt", T0.plusSeconds(3600).atOffset(KST).toString())
                .putArray("flags");
        handler.onTenantStatusChanged(
                new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, T0.atOffset(KST), "001", scheduleEnd));

        TenantSnapshot s2 = tenantSnapshotRepository.findSingleton().orElseThrow();
        assertThat(s2.getCurrentStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(s2.isEnded()).isFalse();
        assertThat(s2.getScheduledStatus()).isEqualTo(TenantStatus.ENDED);
        assertThat(s2.getReservationNo()).isEqualTo(5L);

        // 2-1) 지연된 APPLY(appliedNo=4, changeNo=4) 도착 → current_status/applied_no는 갱신하되 더 큰 예정(changeNo=5)은 유지
        ObjectNode delayedApply = json.createObjectNode()
                .put("tenantId", "001")
                .put("changeType", "APPLY")
                .put("changeNo", 4)
                .put("appliedNo", 4)
                .put("operationStatus", "PAUSED")
                .put("appliedAt", T0.plusSeconds(300).atOffset(KST).toString());
        delayedApply.putNull("reservation");
        handler.onTenantStatusChanged(
                new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, T0.atOffset(KST), "001", delayedApply));

        TenantSnapshot sDelayed = tenantSnapshotRepository.findSingleton().orElseThrow();
        assertThat(sDelayed.getCurrentStatus()).isEqualTo(TenantStatus.PAUSED);
        assertThat(sDelayed.getAppliedNo()).isEqualTo(4L);
        assertThat(sDelayed.getLatestChangeNo()).isEqualTo(5L);
        assertThat(sDelayed.getReservationNo()).isEqualTo(5L);
        assertThat(sDelayed.getScheduledStatus()).isEqualTo(TenantStatus.ENDED);

        // 2-2) REPLACE (changeNo=6, reservationNo=6) → 예정 교체
        ObjectNode replaceSchedule = json.createObjectNode()
                .put("tenantId", "001")
                .put("changeType", "REPLACE")
                .put("changeNo", 6)
                .put("appliedNo", 4)
                .put("operationStatus", "PAUSED")
                .put("appliedAt", T0.plusSeconds(300).atOffset(KST).toString());
        replaceSchedule
                .putObject("reservation")
                .put("reservationNo", 6)
                .put("targetStatus", "ENDED")
                .put("effectiveAt", T0.plusSeconds(7200).atOffset(KST).toString());
        handler.onTenantStatusChanged(
                new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, T0.atOffset(KST), "001", replaceSchedule));
        assertThat(tenantSnapshotRepository.findSingleton().orElseThrow().getReservationNo())
                .isEqualTo(6L);

        // 2-3) CANCEL (changeNo=7, reservation=null) → 예정 제거, 현재 상태 유지
        ObjectNode cancelSchedule = json.createObjectNode()
                .put("tenantId", "001")
                .put("changeType", "CANCEL")
                .put("changeNo", 7)
                .put("appliedNo", 4)
                .put("operationStatus", "PAUSED")
                .put("appliedAt", T0.plusSeconds(300).atOffset(KST).toString());
        cancelSchedule.putNull("reservation");
        handler.onTenantStatusChanged(
                new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, T0.atOffset(KST), "001", cancelSchedule));
        TenantSnapshot sCancelled = tenantSnapshotRepository.findSingleton().orElseThrow();
        assertThat(sCancelled.getCurrentStatus()).isEqualTo(TenantStatus.PAUSED);
        assertThat(sCancelled.getReservationNo()).isNull();
        assertThat(sCancelled.getLatestChangeNo()).isEqualTo(7L);

        // 3) APPLY (ENDED 확정, appliedNo=8, changeNo=8, reservation=null)
        ObjectNode applyEnded = json.createObjectNode()
                .put("tenantId", "001")
                .put("changeType", "APPLY")
                .put("changeNo", 8)
                .put("appliedNo", 8)
                .put("operationStatus", "ENDED")
                .put("appliedAt", T0.plusSeconds(3600).atOffset(KST).toString());
        applyEnded.putNull("reservation");
        handler.onTenantStatusChanged(
                new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, T0.atOffset(KST), "001", applyEnded));

        TenantSnapshot s3 = tenantSnapshotRepository.findSingleton().orElseThrow();
        assertThat(s3.isEnded()).isTrue();
        assertThat(s3.getAppliedNo()).isEqualTo(8L);
        assertThat(s3.getReservationNo()).isNull();

        // 4) E1 중복·역순(appliedNo=3, changeNo=3) 및 타 지자체(002) 이벤트 → 무시
        handler.onTenantStatusChanged(
                new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, T0.atOffset(KST), "001", applyActive));
        handler.onTenantStatusChanged(
                new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, T0.atOffset(KST), "002", applyActive));

        TenantSnapshot s4 = tenantSnapshotRepository.findSingleton().orElseThrow();
        assertThat(s4.isEnded()).isTrue();
        assertThat(s4.getAppliedNo()).isEqualTo(8L);
        assertThat(s4.getLatestChangeNo()).isEqualTo(8L);
    }

    @Test
    @DisplayName("F-RPT-08 API-RPT-15 D-RPT-24 정리 확인은 반영 완료 여부와 미종결·접수 확인 중 건수를 함께 답하고 권한·입력을 검증한다")
    void cleanupCheckReturnsReflectedStatusAndExactCounts() throws Exception {
        // 0) 사본이 아직 없고 ENDED가 미반영일 때 appliedNo=null, isEndReflected=false
        when(tenantPort.fetchStatus("001")).thenReturn(Optional.empty());
        mvc.perform(get(CLEANUP_URL).param("endAppliedNo", "42").with(fromTenant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.appliedNo").doesNotExist())
                .andExpect(jsonPath("$.data.isEndReflected").value(false))
                .andExpect(jsonPath("$.data.openReportCount").value(0))
                .andExpect(jsonPath("$.data.pendingIntakeCount").value(0));

        // 1) ENDED가 예정(scheduled_status=ENDED, latest_change_no=42)일 뿐 아직 APPLY 전이면 false
        tenantSnapshotRepository.saveAndFlush(TenantSnapshot.create(
                TenantStatus.ACTIVE, 10L, T0, T0, 42L, 42L, TenantStatus.ENDED, T0.plusSeconds(3600)));
        mvc.perform(get(CLEANUP_URL).param("endAppliedNo", "42").with(fromTenant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedNo").value(10))
                .andExpect(jsonPath("$.data.isEndReflected").value(false));

        // 비동기 API-TNT-29가 실패(empty)하면 isRecheckNeeded는 true로 유지된다
        verify(tenantPort, timeout(3000).atLeast(2)).fetchStatus("001");
        assertThat(tenantSnapshotRepository.findSingleton().orElseThrow().isRecheckNeeded())
                .isTrue();

        // 2) ENDED 확정(appliedNo=42) 반영 후 건수 집계 검증:
        //    CONFIRMED RECEIVED 1건 + CONFIRMED IN_PROGRESS 1건 → openReportCount=2
        //    PENDING 1건 → pendingIntakeCount=1
        //    CLOSED 1건 + REJECTED 1건 → 집계 제외
        tenantSnapshotRepository.deleteAll();
        tenantSnapshotRepository.flush();
        tenantSnapshotRepository.saveAndFlush(
                TenantSnapshot.create(TenantStatus.ENDED, 42L, T0, T0, 42L, null, null, null));

        reportRepository.saveAndFlush(Report.createInquiry("rpt-cl-open", "key-open", CITIZEN_1, "미종결 문의입니다.", T0));
        Report inProgress = Report.createBreakdown(
                "rpt-cl-prog", "key-prog", CITIZEN_1, ReportSubType.BRAKE, "001-000103", "처리 중 고장입니다.", T0);
        inProgress.confirmIntake("APPLIED", "001-000103", false, false, T0.plusSeconds(5));
        inProgress.applyAcceptedDecision(DecisionKind.RECOVERY_NEEDED, null, false, T0.plusSeconds(10));
        reportRepository.saveAndFlush(inProgress);

        Report closed = Report.createInquiry("rpt-cl-closed", "key-closed", CITIZEN_1, "종결 문의입니다.", T0);
        closed.applyAcceptedDecision(DecisionKind.ANSWERED, "답변 완료", false, T0.plusSeconds(20));
        reportRepository.saveAndFlush(closed);

        Report rejected = Report.createBreakdown(
                "rpt-cl-rej", "key-rej", CITIZEN_1, ReportSubType.BRAKE, "001-000102", "거절 고장입니다.", T0);
        rejected.rejectIntake("RNT_BIKE_NOT_FOUND", CloseReason.UNREGISTERED_BIKE, T0.plusSeconds(5));
        reportRepository.saveAndFlush(rejected);

        reportRepository.saveAndFlush(Report.createBreakdown(
                "rpt-cl-pend", "key-pend", CITIZEN_1, ReportSubType.BRAKE, "001-000101", "브레이크 고장입니다.", T0));

        mvc.perform(get(CLEANUP_URL).param("endAppliedNo", "42").with(fromTenant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.appliedNo").value(42))
                .andExpect(jsonPath("$.data.isEndReflected").value(true))
                .andExpect(jsonPath("$.data.openReportCount").value(2))
                .andExpect(jsonPath("$.data.pendingIntakeCount").value(1));

        // endAppliedNo < 1, 누락, 숫자 아님 → 400 RPT_INVALID_INPUT
        mvc.perform(get(CLEANUP_URL).param("endAppliedNo", "0").with(fromTenant()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_INVALID_INPUT"));
        mvc.perform(get(CLEANUP_URL).with(fromTenant()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_INVALID_INPUT"));
        mvc.perform(get(CLEANUP_URL).param("endAppliedNo", "abc").with(fromTenant()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RPT_INVALID_INPUT"));

        // 허용되지 않은 호출자(FIELD_OPS) → 403 RPT_FORBIDDEN
        mvc.perform(get(CLEANUP_URL)
                        .param("endAppliedNo", "42")
                        .with(TrustedRequests.fromService(ServiceModule.FIELD_OPS, TestNumbers.SEOUL)
                                .tenant(TestNumbers.SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_FORBIDDEN"));

        // 타 지자체 헤더 → 403 RPT_REGION_MISMATCH
        mvc.perform(get(CLEANUP_URL)
                        .param("endAppliedNo", "42")
                        .with(TrustedRequests.fromService(ServiceModule.TENANT).tenant(new TenantId("002"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RPT_REGION_MISMATCH"));
    }

    @Test
    @DisplayName("F-RPT-08 E2 정리 확인 시 종료 미반영이면 false로 답하고, 응답과 별개로 API-TNT-29를 불러 사본을 복구한다")
    void cleanupCheckMissTriggersAsyncReconcileRecovery() throws Exception {
        tenantSnapshotRepository.saveAndFlush(
                TenantSnapshot.create(TenantStatus.ACTIVE, 10L, T0, T0, 10L, null, null, null));

        when(tenantPort.fetchStatus("001"))
                .thenReturn(Optional.of(
                        new TenantStatusSnapshot(TenantStatus.ENDED, 42L, T0.plusSeconds(60), 42L, null, null, null)));

        mvc.perform(get(CLEANUP_URL).param("endAppliedNo", "42").with(fromTenant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedNo").value(10))
                .andExpect(jsonPath("$.data.isEndReflected").value(false));

        // 비동기 복구 완료(DB 커밋)까지 대기
        verify(tenantPort, timeout(3000)).fetchStatus("001");
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            if (tenantSnapshotRepository
                            .findSingleton()
                            .map(TenantSnapshot::getAppliedNo)
                            .orElse(0L)
                    == 42L) {
                break;
            }
            Thread.sleep(20);
        }

        // 사본이 ENDED(42)로 복구되고 isRecheckNeeded=false로 정리되었는지 재조회 확인
        mvc.perform(get(CLEANUP_URL).param("endAppliedNo", "42").with(fromTenant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedNo").value(42))
                .andExpect(jsonPath("$.data.isEndReflected").value(true));

        assertThat(tenantSnapshotRepository.findSingleton().orElseThrow().isRecheckNeeded())
                .isFalse();
    }

    @Test
    @DisplayName("F-RPT-08 사본 행이 없을 때 처음 받은 EV-TNT-02 APPLY로 행을 생성하고 2-pod 동시 수신에도 한 행만 저장한다")
    void firstApplyCreatesSnapshotRowWhenAbsent() throws Exception {
        assertThat(tenantSnapshotRepository.findSingleton()).isEmpty();

        ObjectNode firstApply = json.createObjectNode()
                .put("tenantId", "001")
                .put("changeType", "APPLY")
                .put("changeNo", 1)
                .put("appliedNo", 1)
                .put("operationStatus", "ACTIVE")
                .put("appliedAt", T0.atOffset(KST).toString());
        EventEnvelope event = new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, T0.atOffset(KST), "001", firstApply);

        var outcomes = ConcurrentCalls.twice(() -> {
            handler.onTenantStatusChanged(event);
            return true;
        });
        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());

        TenantSnapshot created = tenantSnapshotRepository.findSingleton().orElseThrow();
        assertThat(created.getCurrentStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(created.getAppliedNo()).isEqualTo(1L);
        assertThat(created.getLatestChangeNo()).isEqualTo(1L);
        assertThat(created.getReservationNo()).isNull();
    }

    @Test
    @DisplayName("F-RPT-08 일일 사본 대조는 실패(empty) 시 기존 사본을 유지하고, 정상 응답 시 더 큰 번호만 반영하며 늦은 응답은 덮지 않는다")
    void dailyReconcilePreservesExistingOnFailureAndUpdatesOnNewer() {
        tenantSnapshotRepository.saveAndFlush(
                TenantSnapshot.create(TenantStatus.ACTIVE, 10L, T0, T0, 10L, null, null, null));

        when(tenantPort.fetchStatus("001")).thenReturn(Optional.empty());
        assertThat(reconcileTenantSnapshot.execute()).isFalse();
        assertThat(tenantSnapshotRepository.findSingleton().orElseThrow().getAppliedNo())
                .isEqualTo(10L);

        when(tenantPort.fetchStatus("001"))
                .thenReturn(Optional.of(
                        new TenantStatusSnapshot(TenantStatus.ENDED, 15L, T0.plusSeconds(120), 15L, null, null, null)));
        assertThat(reconcileTenantSnapshot.execute()).isTrue();

        TenantSnapshot updated = tenantSnapshotRepository.findSingleton().orElseThrow();
        assertThat(updated.getCurrentStatus()).isEqualTo(TenantStatus.ENDED);
        assertThat(updated.getAppliedNo()).isEqualTo(15L);

        // 늦게 온 오래된 API-TNT-29 응답(appliedNo=10, latestChangeNo=10)은 더 최신 사본(15)을 덮어쓰지 않는다
        when(tenantPort.fetchStatus("001"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        TenantStatus.ACTIVE, 10L, T0, 10L, 10L, TenantStatus.PAUSED, T0.plusSeconds(60))));
        assertThat(reconcileTenantSnapshot.execute()).isTrue();

        TenantSnapshot afterStale = tenantSnapshotRepository.findSingleton().orElseThrow();
        assertThat(afterStale.getCurrentStatus()).isEqualTo(TenantStatus.ENDED);
        assertThat(afterStale.getAppliedNo()).isEqualTo(15L);
        assertThat(afterStale.getLatestChangeNo()).isEqualTo(15L);
        assertThat(afterStale.getReservationNo()).isNull();
    }
}
