package com.moduta.mileage.application.earn;

import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.mileage.application.budget.MileageAlertEvents;
import com.moduta.mileage.application.port.RegionalRentalPort;
import com.moduta.mileage.application.port.RegionalRentalPort.DailyRentalItem;
import com.moduta.mileage.application.port.RegionalRentalPort.DailyRentalsPage;
import com.moduta.mileage.application.port.RegionalRentalPort.FetchResult;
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
    private static final int MAX_DAYS_PER_RUN = 30;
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

        // 누락일 행은 빠짐없이 모두 생성하고, 한 회차에 처리하는 날짜 수만 MAX_DAYS_PER_RUN으로 제한한다
        LocalDate endTargetDate =
                (tenantRow.closeDate() != null && tenantRow.closeDate().isBefore(yesterdayKst))
                        ? tenantRow.closeDate()
                        : yesterdayKst;
        transactionTemplate.executeWithoutResult(status -> ensureTargetDays(tenantId, endTargetDate));

        List<LocalDate> pendingDates = earnReconcileRepository.findPendingDates(tenantId);
        boolean hadUnavailable = false;
        int processedDays = 0;

        for (LocalDate targetDate : pendingDates) {
            if (processedDays >= MAX_DAYS_PER_RUN) {
                break;
            }
            processedDays++;
            DayOutcome dayOutcome = reconcileOneDay(tenantId, targetDate);
            if (dayOutcome == DayOutcome.UNAVAILABLE) {
                // 연결 실패·503 같은 실제 무응답일 때만 그 지자체를 멈추고 무응답으로 센다
                hadUnavailable = true;
                break;
            }
            // 특정 날짜의 4xx·500·계약 위반(FAILED)은 그 날짜만 PENDING으로 두고 다음 날짜로 계속 진행한다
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
        boolean recheckComplete = false;

        // 3단계(적용 이력 복구 대조): 이력이 연속 확보된 상태면 대기 재개 및 DONE 재판정 실행
        if (historyReady) {
            boolean waitingResumeOk = true;
            try {
                waitingEarnProcessorPort.processWaitingHistory(tenantId);
            } catch (RuntimeException e) {
                waitingResumeOk = false;
                log.warn("F-MIL-12 이력 대기 적립 재개 실패 tenantId={}: {}", tenantId, e.getMessage());
            }
            RecheckRecoveredEarns.RecheckSummary recheckSummary = recheckRecoveredEarns.execute(tenantId);
            recheckComplete = waitingResumeOk && !recheckSummary.hasUnfinished();
        }

        // E2: 실제 무응답 카운트 및 7일 연속 무응답 시 EXCLUDED + EV-COM-01
        if (hadUnavailable) {
            handleNoResponse(tenantId, todayKst, snapshot);
            return false;
        }

        // 4단계: 마감 날짜까지 대조 및 이력 복구 재판정 완료 확인 후 CLOSED 전환
        if (recheckComplete) {
            tryCloseTenant(tenantId, contiguousLastDone, snapshot);
        }
        return true;
    }

    private void ensureTargetDays(String tenantId, LocalDate endTargetDate) {
        Optional<LocalDate> maxExisting = earnReconcileRepository.findMaxTargetDate(tenantId);
        if (maxExisting.isEmpty()) {
            earnReconcileRepository.insertDayIfAbsent(tenantId, endTargetDate);
            return;
        }
        LocalDate startDate = maxExisting.get().plusDays(1);
        for (LocalDate d = startDate; !d.isAfter(endTargetDate); d = d.plusDays(1)) {
            earnReconcileRepository.insertDayIfAbsent(tenantId, d);
        }
    }

    private DayOutcome reconcileOneDay(String tenantId, LocalDate targetDate) {
        // 1) 최초 종료(FIRST_END) 조회 및 누락 채우기
        UsageReconcileResult firstResult = reconcileUsage(tenantId, targetDate, USAGE_FIRST_END, false);
        if (firstResult.unavailable()) {
            persistPartialProgress(tenantId, targetDate, firstResult, null);
            return DayOutcome.UNAVAILABLE;
        }
        if (firstResult.failed()) {
            persistPartialProgress(tenantId, targetDate, firstResult, null);
            return DayOutcome.FAILED;
        }

        // 2) 정정 재전송(CORRECTED) 조회 및 미처리 정정 채우기
        UsageReconcileResult corrResult = reconcileUsage(tenantId, targetDate, USAGE_CORRECTED, true);
        if (corrResult.unavailable()) {
            persistPartialProgress(tenantId, targetDate, firstResult, corrResult);
            return DayOutcome.UNAVAILABLE;
        }
        if (corrResult.failed()) {
            persistPartialProgress(tenantId, targetDate, firstResult, corrResult);
            return DayOutcome.FAILED;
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
            boolean historyChecked = isHistoryVerifiedThrough(snap, targetDate)
                    && !earnReconcileRepository.existsWaitingHistory(tenantId);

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

    /**
     * 후속 페이지·후속 usage가 실패하거나 FAILED(4xx·형식 오류) 응답을 받았을 때도
     * 이미 수신한 응답 사실(no_response_days=0), 마감일, 부분 보완 건수를 보존한다.
     */
    private void persistPartialProgress(
            String tenantId,
            LocalDate targetDate,
            UsageReconcileResult firstResult,
            @Nullable UsageReconcileResult corrResult) {
        boolean anyResponded = firstResult.responded() || (corrResult != null && corrResult.responded());
        if (!anyResponded) {
            return;
        }
        LocalDate receivedCloseDate = firstResult.reconClosedDate() != null
                ? firstResult.reconClosedDate()
                : (corrResult == null ? null : corrResult.reconClosedDate());
        int totalFilled = firstResult.filledCount() + (corrResult == null ? 0 : corrResult.filledCount());

        transactionTemplate.executeWithoutResult(status -> {
            earnReconcileRepository.recordResponseAndCloseDate(tenantId, receivedCloseDate);
            if (receivedCloseDate != null) {
                ensureTargetDays(tenantId, receivedCloseDate);
                earnReconcileRepository.insertDayIfAbsent(tenantId, receivedCloseDate);
            }
            if (firstResult.hasCounts() || (corrResult != null && corrResult.hasCounts()) || totalFilled > 0) {
                earnReconcileRepository.updateDayProgress(
                        tenantId,
                        targetDate,
                        firstResult.hasCounts() ? firstResult.remoteCount() : null,
                        firstResult.hasCounts() ? firstResult.localCount() : null,
                        (corrResult != null && corrResult.hasCounts()) ? corrResult.remoteCount() : null,
                        (corrResult != null && corrResult.hasCounts()) ? corrResult.localCount() : null,
                        totalFilled,
                        false);
            }
        });
    }

    private UsageReconcileResult reconcileUsage(
            String tenantId, LocalDate targetDate, String usage, boolean correction) {
        FetchResult firstFetch = regionalRentalPort.fetchDailyRentals(tenantId, usage, targetDate, null, PAGE_SIZE);
        if (firstFetch.isUnavailable()) {
            return UsageReconcileResult.unavailableResult();
        }
        if (!firstFetch.isOk() || firstFetch.page() == null) {
            return UsageReconcileResult.failedResult();
        }
        DailyRentalsPage page = firstFetch.page();
        int remoteCount = page.totalCount();
        LocalDate reconClosedDate = page.reconClosed() ? page.reconClosedDate() : null;

        int localBefore = correction
                ? earnReconcileRepository.countCorrectionByDate(tenantId, targetDate)
                : earnReconcileRepository.countFirstByDate(tenantId, targetDate);

        // FIRST_END: 건수가 다를 때만 목록 전체를 받아 누락을 채움
        // CORRECTED: 정정이 1건 이상 있으면(최초 종료 건수가 같아도) 목록을 끝까지 받아 확인(F-MIL-12 2단계)
        boolean needScan = correction ? (remoteCount > 0) : (localBefore != remoteCount);
        if (!needScan) {
            return new UsageReconcileResult(
                    true, true, false, false, true, remoteCount, localBefore, 0, reconClosedDate);
        }

        boolean paginationComplete = false;
        boolean anyItemFailed = false;
        Set<String> seenCursors = new HashSet<>();
        DailyRentalsPage current = page;

        for (int pageIdx = 0; pageIdx < MAX_PAGES; pageIdx++) {
            for (DailyRentalItem item : current.items()) {
                try {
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
                } catch (RuntimeException e) {
                    anyItemFailed = true;
                    log.warn(
                            "F-MIL-12 대여 건 적립 대조 실패 tenantId={} usage={} date={} rentalId={}: {}",
                            tenantId,
                            usage,
                            targetDate,
                            item.rentalId(),
                            e.getMessage());
                }
            }
            if (current.reconClosed() && current.reconClosedDate() != null && reconClosedDate == null) {
                reconClosedDate = current.reconClosedDate();
            }

            String nextCursor = current.nextCursor();
            if (nextCursor == null) {
                paginationComplete = !anyItemFailed;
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
            FetchResult nextFetch =
                    regionalRentalPort.fetchDailyRentals(tenantId, usage, targetDate, nextCursor, PAGE_SIZE);
            if (!nextFetch.isOk() || nextFetch.page() == null) {
                // 중간 페이지 실패: 이미 처리된 건수·마감일을 보존하면서 UNAVAILABLE/FAILED 분류를 호출자에게 전달한다
                int localAfterPartial = correction
                        ? earnReconcileRepository.countCorrectionByDate(tenantId, targetDate)
                        : earnReconcileRepository.countFirstByDate(tenantId, targetDate);
                return new UsageReconcileResult(
                        true,
                        true,
                        nextFetch.isUnavailable(),
                        !nextFetch.isUnavailable(),
                        false,
                        remoteCount,
                        localAfterPartial,
                        Math.max(0, localAfterPartial - localBefore),
                        reconClosedDate);
            }
            current = nextFetch.page();
        }

        int localAfter = correction
                ? earnReconcileRepository.countCorrectionByDate(tenantId, targetDate)
                : earnReconcileRepository.countFirstByDate(tenantId, targetDate);
        return new UsageReconcileResult(
                true,
                true,
                false,
                false,
                paginationComplete,
                remoteCount,
                localAfter,
                Math.max(0, localAfter - localBefore),
                reconClosedDate);
    }

    /**
     * tenant가 응답해 대조 날짜(KST)가 끝난 뒤의 시각에 사본·적용 이력을 확인했고 누락(historyGap)이 없을 때만 true.
     * tenant가 무응답인 날에는 EV-TNT-02 누락 여부를 알 수 없으므로 확인 완료로 보지 않는다(F-MIL-12 1단계).
     */
    private static boolean isHistoryVerifiedThrough(@Nullable TenantSnapshotRow snapshot, LocalDate targetDate) {
        if (snapshot == null || snapshot.historyGap() || snapshot.checkedAt() == null) {
            return false;
        }
        Instant targetDateEndExclusive = targetDate.plusDays(1).atStartOfDay().toInstant(KST);
        return !snapshot.checkedAt().isBefore(targetDateEndExclusive);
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

    private void tryCloseTenant(
            String tenantId, @Nullable LocalDate contiguousLastDone, @Nullable TenantSnapshotRow snapshot) {
        if (contiguousLastDone == null || snapshot == null) {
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
            if (!isHistoryVerifiedThrough(snapshot, closeDate)) {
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
        UNAVAILABLE,
        FAILED
    }

    private record UsageReconcileResult(
            boolean responded,
            boolean hasCounts,
            boolean unavailable,
            boolean failed,
            boolean paginationComplete,
            int remoteCount,
            int localCount,
            int filledCount,
            @Nullable LocalDate reconClosedDate) {

        static UsageReconcileResult unavailableResult() {
            return new UsageReconcileResult(false, false, true, false, false, 0, 0, 0, null);
        }

        static UsageReconcileResult failedResult() {
            return new UsageReconcileResult(true, false, false, true, false, 0, 0, 0, null);
        }
    }
}
