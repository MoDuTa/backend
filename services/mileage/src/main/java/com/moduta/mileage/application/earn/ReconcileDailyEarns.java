package com.moduta.mileage.application.earn;

import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.mileage.application.budget.MileageAlertEvents;
import com.moduta.mileage.application.port.RegionalRentalPort;
import com.moduta.mileage.application.port.RegionalRentalPort.DailyRentalItem;
import com.moduta.mileage.application.port.RegionalRentalPort.DailyRentalsPage;
import com.moduta.mileage.application.port.WaitingEarnProcessorPort;
import com.moduta.mileage.application.target.ReconcileTenantSnapshots;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantSnapshotRow;
import com.moduta.mileage.domain.earn.EarnReconcileRepository;
import com.moduta.mileage.domain.earn.EarnReconcileRepository.EarnReconcileTenantRow;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-12 적립 대조(D-MIL-24·34·41·44).
 *
 * <p>매일 03:30 KST(안) 지자체별로 ① 사본·적용 이력 확인/복구 → ② 전날·PENDING·누락일의 최초 종료·정정 대조(API-RNT-41)
 * → ③ 복구 구간 이력 대기 재개 및 DONE 재판정(earn_recheck) → ④ 마감(CLOSED)·7일 연속 무응답 제외(EXCLUDED + EV-COM-01)를 실행한다.
 */
@Service
@RequiredArgsConstructor
public class ReconcileDailyEarns {

    private static final Logger log = LoggerFactory.getLogger(ReconcileDailyEarns.class);
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final int PAGE_SIZE = 1000;
    private static final int MAX_PAGES = 1000;
    private static final int MAX_BACKFILL_DAYS = 30;
    private static final int NO_RESPONSE_EXCLUDE_DAYS = 7;
    private static final String USAGE_FIRST_END = "FIRST_END";
    private static final String USAGE_CORRECTED = "CORRECTED";

    private final ReconcileTenantSnapshots reconcileTenantSnapshots;
    private final RegionalRentalPort regionalRentalPort;
    private final EarnReconcileRepository earnReconcileRepository;
    private final TenantSnapshotRepository snapshotRepository;
    private final ProcessRideEndedEarn processRideEndedEarn;
    private final WaitingEarnProcessorPort waitingEarnProcessorPort;
    private final RecheckRecoveredEarns recheckRecoveredEarns;
    private final Outbox outbox;
    private final TransactionTemplate transactionTemplate;
    private final DatabaseTime databaseTime;

    /** 전체 대조 대상 지자체의 일일 적립 대조를 실행하고 정상 응답을 받은 지자체 수를 돌려준다. */
    public int execute() {
        // 1단계: 기존 지자체 상태 사본·적용 이력 대조(F-MIL-05) 먼저 실행
        reconcileTenantSnapshots.execute();

        // 운영 개시(ACTIVE/PAUSED/ENDED)에 도달한 지자체를 대조 대상으로 등록
        List<String> eligible = earnReconcileRepository.findEligibleSnapshotTenantIds();
        for (String tenantId : eligible) {
            transactionTemplate.executeWithoutResult(status -> earnReconcileRepository.insertTenantIfAbsent(tenantId));
        }

        LocalDate todayKst = databaseTime.now().atOffset(KST).toLocalDate();
        LocalDate yesterdayKst = todayKst.minusDays(1);

        List<String> activeTenants = earnReconcileRepository.findActiveTenantIds();
        int succeeded = 0;
        for (String tenantId : activeTenants) {
            try {
                if (reconcileTenant(tenantId, todayKst, yesterdayKst)) {
                    succeeded++;
                }
            } catch (RuntimeException e) {
                log.warn("F-MIL-12 적립 대조 실패 tenantId={}: {}", tenantId, e.getMessage());
            }
        }
        return succeeded;
    }

    private boolean reconcileTenant(String tenantId, LocalDate todayKst, LocalDate yesterdayKst) {
        EarnReconcileTenantRow tenantRow =
                earnReconcileRepository.findTenant(tenantId).orElse(null);
        if (tenantRow == null || !"ACTIVE".equals(tenantRow.status())) {
            return false;
        }

        // 대조 대상 날짜(어제 + 누락일 백필 + 기존 PENDING) 확보
        LocalDate endTargetDate =
                (tenantRow.closeDate() != null && tenantRow.closeDate().isBefore(yesterdayKst))
                        ? tenantRow.closeDate()
                        : yesterdayKst;
        transactionTemplate.executeWithoutResult(status -> ensureTargetDays(tenantId, endTargetDate));

        List<LocalDate> pendingDates = earnReconcileRepository.findPendingDates(tenantId);
        boolean hadNoResponse = false;

        for (LocalDate targetDate : pendingDates) {
            DayOutcome dayOutcome = reconcileOneDay(tenantId, targetDate);
            if (dayOutcome == DayOutcome.NO_RESPONSE) {
                hadNoResponse = true;
                break;
            }
        }

        // 연속 완료일(last_done_date) 갱신
        Optional<LocalDate> contiguousLastDoneOpt = transactionTemplate.execute(status -> {
            LocalDate lastDone = computeContiguousLastDone(tenantId);
            earnReconcileRepository.updateLastDoneDate(tenantId, lastDone);
            return Optional.ofNullable(lastDone);
        });
        LocalDate contiguousLastDone = contiguousLastDoneOpt == null ? null : contiguousLastDoneOpt.orElse(null);

        TenantSnapshotRow snapshot = snapshotRepository.findByTenantId(tenantId).orElse(null);
        boolean historyReady = snapshot != null && !snapshot.historyGap();

        // 3단계(적용 이력 복구 대조): 이력이 연속 확보된 상태면 대기 재개 및 DONE 재판정 실행
        if (historyReady) {
            try {
                waitingEarnProcessorPort.processWaitingHistory(tenantId);
            } catch (RuntimeException e) {
                log.warn("F-MIL-12 이력 대기 적립 재개 실패 tenantId={}: {}", tenantId, e.getMessage());
            }
            recheckRecoveredEarns.execute(tenantId);
        }

        // E2: 무응답 카운트 및 7일 연속 무응답 시 EXCLUDED + EV-COM-01
        if (hadNoResponse) {
            handleNoResponse(tenantId, todayKst, snapshot);
            return false;
        }

        // 4단계: 마감 날짜까지 대조 완료 확인 후 CLOSED 전환
        tryCloseTenant(tenantId, contiguousLastDone, historyReady);
        return true;
    }

    private void ensureTargetDays(String tenantId, LocalDate endTargetDate) {
        Optional<LocalDate> maxExisting = earnReconcileRepository.findMaxTargetDate(tenantId);
        if (maxExisting.isEmpty()) {
            earnReconcileRepository.insertDayIfAbsent(tenantId, endTargetDate);
            return;
        }
        LocalDate startDate = maxExisting.get().plusDays(1);
        LocalDate minAllowed = endTargetDate.minusDays(MAX_BACKFILL_DAYS - 1L);
        if (startDate.isBefore(minAllowed)) {
            startDate = minAllowed;
        }
        for (LocalDate d = startDate; !d.isAfter(endTargetDate); d = d.plusDays(1)) {
            earnReconcileRepository.insertDayIfAbsent(tenantId, d);
        }
    }

    private DayOutcome reconcileOneDay(String tenantId, LocalDate targetDate) {
        // 1) 최초 종료(FIRST_END) 조회 및 누락 채우기
        UsageReconcileResult firstResult = reconcileUsage(tenantId, targetDate, USAGE_FIRST_END, false);
        if (firstResult.noResponse()) {
            return DayOutcome.NO_RESPONSE;
        }

        // 2) 정정 재전송(CORRECTED) 조회 및 미처리 정정 채우기
        UsageReconcileResult corrResult = reconcileUsage(tenantId, targetDate, USAGE_CORRECTED, true);
        if (corrResult.noResponse()) {
            return DayOutcome.NO_RESPONSE;
        }

        int totalFilled = firstResult.filledCount() + corrResult.filledCount();
        LocalDate receivedCloseDate =
                firstResult.reconClosedDate() != null ? firstResult.reconClosedDate() : corrResult.reconClosedDate();

        transactionTemplate.executeWithoutResult(status -> {
            earnReconcileRepository.recordResponseAndCloseDate(tenantId, receivedCloseDate);
            if (receivedCloseDate != null) {
                ensureTargetDays(tenantId, receivedCloseDate);
                earnReconcileRepository.insertDayIfAbsent(tenantId, receivedCloseDate);
            }

            TenantSnapshotRow snap = snapshotRepository.findByTenantId(tenantId).orElse(null);
            boolean historyChecked =
                    snap != null && !snap.historyGap() && !earnReconcileRepository.existsWaitingHistory(tenantId);

            boolean countsMatch = firstResult.paginationComplete()
                    && corrResult.paginationComplete()
                    && firstResult.remoteCount() == firstResult.localCount()
                    && corrResult.remoteCount() == corrResult.localCount();

            if (countsMatch && historyChecked) {
                earnReconcileRepository.markDayDone(
                        tenantId,
                        targetDate,
                        firstResult.remoteCount(),
                        firstResult.localCount(),
                        corrResult.remoteCount(),
                        corrResult.localCount(),
                        totalFilled,
                        databaseTime.now());
            } else {
                earnReconcileRepository.updateDayProgress(
                        tenantId,
                        targetDate,
                        firstResult.remoteCount(),
                        firstResult.localCount(),
                        corrResult.remoteCount(),
                        corrResult.localCount(),
                        totalFilled,
                        historyChecked);
            }
        });
        return DayOutcome.RESPONDED;
    }

    private UsageReconcileResult reconcileUsage(
            String tenantId, LocalDate targetDate, String usage, boolean correction) {
        Optional<DailyRentalsPage> firstPageOpt =
                regionalRentalPort.fetchDailyRentals(tenantId, usage, targetDate, null, PAGE_SIZE);
        if (firstPageOpt.isEmpty()) {
            return UsageReconcileResult.noResponseResult();
        }
        DailyRentalsPage page = firstPageOpt.get();
        int remoteCount = page.totalCount();
        LocalDate reconClosedDate = page.reconClosed() ? page.reconClosedDate() : null;

        int localBefore = correction
                ? earnReconcileRepository.countCorrectionByDate(tenantId, targetDate)
                : earnReconcileRepository.countFirstByDate(tenantId, targetDate);

        // FIRST_END: 건수가 다를 때만 목록 전체를 받아 누락을 채움
        // CORRECTED: 정정이 1건 이상 있으면(최초 종료 건수가 같아도) 목록을 끝까지 받아 확인(F-MIL-12 2단계)
        boolean needScan = correction ? (remoteCount > 0) : (localBefore != remoteCount);
        if (!needScan) {
            return new UsageReconcileResult(false, true, remoteCount, localBefore, 0, reconClosedDate);
        }

        boolean paginationComplete = false;
        Set<String> seenCursors = new HashSet<>();
        DailyRentalsPage current = page;

        for (int pageIdx = 0; pageIdx < MAX_PAGES; pageIdx++) {
            for (DailyRentalItem item : current.items()) {
                processRideEndedEarn.execute(new ProcessRideEndedEarn.Command(
                        tenantId,
                        item.endedAt(),
                        item.rentalId(),
                        item.userId(),
                        item.startedAt(),
                        item.rentStationId(),
                        item.dueAt(),
                        item.endedAt(),
                        item.returnStationId(),
                        item.endReason(),
                        item.lateReturn(),
                        correction || item.correction(),
                        "RECONCILE",
                        targetDate));
            }
            if (current.reconClosed() && current.reconClosedDate() != null && reconClosedDate == null) {
                reconClosedDate = current.reconClosedDate();
            }

            String nextCursor = current.nextCursor();
            if (nextCursor == null) {
                paginationComplete = true;
                break;
            }
            if (!seenCursors.add(nextCursor)) {
                log.warn(
                        "F-MIL-12 API-RNT-41 반복 커서 감지 tenantId={} usage={} date={} cursor={}",
                        tenantId,
                        usage,
                        targetDate,
                        nextCursor);
                break;
            }
            Optional<DailyRentalsPage> nextOpt =
                    regionalRentalPort.fetchDailyRentals(tenantId, usage, targetDate, nextCursor, PAGE_SIZE);
            if (nextOpt.isEmpty()) {
                // 중간 페이지 실패: 이미 처리된 건은 유지하고 날짜는 PENDING으로 남김(E1)
                int localAfterPartial = correction
                        ? earnReconcileRepository.countCorrectionByDate(tenantId, targetDate)
                        : earnReconcileRepository.countFirstByDate(tenantId, targetDate);
                return new UsageReconcileResult(
                        false,
                        false,
                        remoteCount,
                        localAfterPartial,
                        Math.max(0, localAfterPartial - localBefore),
                        reconClosedDate);
            }
            current = nextOpt.get();
        }

        int localAfter = correction
                ? earnReconcileRepository.countCorrectionByDate(tenantId, targetDate)
                : earnReconcileRepository.countFirstByDate(tenantId, targetDate);
        return new UsageReconcileResult(
                false,
                paginationComplete,
                remoteCount,
                localAfter,
                Math.max(0, localAfter - localBefore),
                reconClosedDate);
    }

    private @Nullable LocalDate computeContiguousLastDone(String tenantId) {
        Optional<LocalDate> oldestPending = earnReconcileRepository.findOldestPendingDate(tenantId);
        if (oldestPending.isEmpty()) {
            return earnReconcileRepository.findMaxDoneDate(tenantId).orElse(null);
        }
        return earnReconcileRepository
                .findMaxDoneDateBefore(tenantId, oldestPending.get())
                .orElse(null);
    }

    private void handleNoResponse(String tenantId, LocalDate todayKst, @Nullable TenantSnapshotRow snapshot) {
        transactionTemplate.executeWithoutResult(status -> {
            Optional<EarnReconcileTenantRow> lockedOpt = earnReconcileRepository.lockTenant(tenantId);
            if (lockedOpt.isEmpty() || !"ACTIVE".equals(lockedOpt.get().status())) {
                return;
            }
            earnReconcileRepository.recordNoResponse(tenantId, todayKst);
            EarnReconcileTenantRow updated =
                    earnReconcileRepository.findTenant(tenantId).orElse(null);
            if (updated == null) {
                return;
            }
            boolean isEnded = snapshot != null && snapshot.currentStatus() == TenantStatus.ENDED;
            if (isEnded && updated.closeDate() == null && updated.noResponseDays() >= NO_RESPONSE_EXCLUDE_DAYS) {
                Instant now = databaseTime.now();
                if (earnReconcileRepository.markTenantExcluded(tenantId, now)) {
                    MileageAlertEvents.publishEarnReconcileExcluded(
                            outbox, tenantId, updated.noResponseDays(), updated.lastDoneDate(), now);
                }
            }
        });
    }

    private void tryCloseTenant(String tenantId, @Nullable LocalDate contiguousLastDone, boolean historyReady) {
        if (!historyReady || contiguousLastDone == null) {
            return;
        }
        transactionTemplate.executeWithoutResult(status -> {
            Optional<EarnReconcileTenantRow> lockedOpt = earnReconcileRepository.lockTenant(tenantId);
            if (lockedOpt.isEmpty() || !"ACTIVE".equals(lockedOpt.get().status())) {
                return;
            }
            LocalDate closeDate = lockedOpt.get().closeDate();
            if (closeDate == null || contiguousLastDone.isBefore(closeDate)) {
                return;
            }
            if (earnReconcileRepository.existsWaitingHistory(tenantId)) {
                return;
            }
            if (earnReconcileRepository.countPendingDays(tenantId) > 0) {
                return;
            }
            if (!earnReconcileRepository.existsDoneDay(tenantId, closeDate)) {
                return;
            }
            earnReconcileRepository.markTenantClosed(tenantId, contiguousLastDone, databaseTime.now());
        });
    }

    private enum DayOutcome {
        RESPONDED,
        NO_RESPONSE
    }

    private record UsageReconcileResult(
            boolean noResponse,
            boolean paginationComplete,
            int remoteCount,
            int localCount,
            int filledCount,
            @Nullable LocalDate reconClosedDate) {

        static UsageReconcileResult noResponseResult() {
            return new UsageReconcileResult(true, false, 0, 0, 0, null);
        }
    }
}
