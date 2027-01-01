package com.moduta.statistics.application.recon;

import com.moduta.common.tenant.TenantStatus;
import com.moduta.statistics.application.port.RegionalRentalPort;
import com.moduta.statistics.application.port.RegionalRentalPort.DailyRentalCountsPage;
import com.moduta.statistics.application.port.RegionalRentalPort.DailyRentalItem;
import com.moduta.statistics.application.port.RegionalRentalPort.DailyRentalsPage;
import com.moduta.statistics.application.port.RegionalRentalPort.FetchResult;
import com.moduta.statistics.application.port.RegionalRentalPort.UnusedFixItem;
import com.moduta.statistics.application.port.RegionalRentalPort.UnusedFixesPage;
import com.moduta.statistics.config.StatisticsProperties;
import com.moduta.statistics.domain.copy.TenantCopyRepository;
import com.moduta.statistics.domain.copy.TenantCopyRepository.TenantSnapshotRow;
import com.moduta.statistics.domain.recon.ReconRepository;
import com.moduta.statistics.domain.recon.ReconRepository.ReconPendingRow;
import com.moduta.statistics.domain.recon.ReconRepository.ReconScopeRow;
import com.moduta.statistics.domain.usage.AnonKeyHasher;
import com.moduta.statistics.domain.usage.UsageAggregateRepository;
import com.moduta.statistics.domain.usage.UsageAggregateRepository.DailyLockRow;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-STT-04 일 1회 실제 기록 대조·보정 및 보관 기간 파기(D-STT-09·10·15·16·17·18).
 *
 * <p>① 지자체 사본·이력 대조(API-TNT-29~31) → ② 대조 대상 지자체별 정정 재전송·미이용 정정 목록 대조(API-RNT-41·42) →
 * ③ 시작일별 유효 건수 대조(API-RNT-40) 및 차이·정정일 전량 목록 재구성(API-RNT-41 RECOUNT) →
 * ④ 대조 마감 완료(`COMPLETED`)·7일 연속 무응답 제외(`NO_RESPONSE`) → ⑤ 보관 기간 파기(24개월·90일·1년) 순서로 실행한다.
 */
@Service
@RequiredArgsConstructor
public class ReconcileDailyUsage {

    private static final Logger log = LoggerFactory.getLogger(ReconcileDailyUsage.class);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String USAGE_RECOUNT = "RECOUNT";
    private static final String USAGE_CORRECTED = "CORRECTED";
    private static final int MAX_COUNT_CHUNK_DAYS = 31;
    private static final int MAX_CORRECTION_BACKFILL_DAYS = 30;
    private static final int MAX_PAGES = 1000;

    private final ReconcileTenantCopies reconcileTenantCopies;
    private final RegionalRentalPort regionalRentalPort;
    private final ReconRepository reconRepository;
    private final TenantCopyRepository tenantCopyRepository;
    private final UsageAggregateRepository usageAggregateRepository;
    private final AnonKeyHasher anonKeyHasher;
    private final StatisticsProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    /** 전체 대조 대상 지자체의 일일 대조와 보관 기간 파기를 실행하고 응답을 받은 지자체 수를 반환한다. */
    public int execute() {
        reconcileTenantCopies.execute();

        List<String> eligibleTenants = reconRepository.findEligibleScopeTenantIds();
        for (String tenantId : eligibleTenants) {
            transactionTemplate.executeWithoutResult(
                    status -> reconRepository.ensureScopeExists(tenantId, ReconRepository.SOURCE_RENTAL));
        }
        transactionTemplate.executeWithoutResult(
                status -> reconRepository.reopenCompletedScopesWithPending(ReconRepository.SOURCE_RENTAL));

        Instant now = clock.instant();
        LocalDate batchDate = now.atZone(KST).toLocalDate();
        LocalDate yesterday = batchDate.minusDays(1);

        List<ReconScopeRow> activeScopes = reconRepository.findActiveScopes(ReconRepository.SOURCE_RENTAL);
        int respondedTenants = 0;
        for (ReconScopeRow scope : activeScopes) {
            try {
                if (reconcileTenant(scope, batchDate, yesterday)) {
                    respondedTenants++;
                }
            } catch (RuntimeException e) {
                log.warn("F-STT-04 지자체 대조 중 예외 발생 tenantId={}: {}", scope.tenantId(), e.getMessage());
            }
        }

        purgeExpiredData(batchDate);
        return respondedTenants;
    }

    private boolean reconcileTenant(ReconScopeRow scope, LocalDate batchDate, LocalDate yesterday) {
        String tenantId = scope.tenantId();
        TenantRunState state = new TenantRunState(scope.closingDate());
        Map<LocalDate, Set<String>> unusedFixRentalIdsByDate = new HashMap<>();

        // 1단계: 정정 재전송 목록(RESEND_LIST) 및 미이용 정정 목록(UNUSED_LIST) 대조
        reconcileResendLists(tenantId, batchDate, yesterday, state);
        if (!state.unavailable) {
            reconcileUnusedLists(tenantId, batchDate, yesterday, state, unusedFixRentalIdsByDate);
        } else {
            recordSkippedCorrectionPending(tenantId, ReconRepository.KIND_UNUSED_LIST, batchDate, yesterday, state);
        }

        // 2단계: 대여 시작일별 유효 건수 대조(API-RNT-40) 및 차이·정정일 전량 목록 재구성(API-RNT-41 RECOUNT)
        if (!state.unavailable) {
            reconcileRentalCountsAndRebuilds(tenantId, batchDate, yesterday, state, unusedFixRentalIdsByDate);
        }
        if (state.unavailable) {
            recordSkippedRentalTargets(tenantId, batchDate, yesterday, state);
        }

        // 3단계: 대조 마감 완료 및 운영 종료 지자체 7일 연속 무응답 제외(F-STT-04 E3)
        Instant finishedAt = clock.instant();
        transactionTemplate.executeWithoutResult(status -> {
            if (state.responded) {
                reconRepository.recordResponse(tenantId, ReconRepository.SOURCE_RENTAL, batchDate, state.maxDoneDate);
                reconRepository.completeScopeIfReady(tenantId, ReconRepository.SOURCE_RENTAL, finishedAt);
            } else if (state.unavailable) {
                reconRepository.recordNoResponse(tenantId, ReconRepository.SOURCE_RENTAL, batchDate);
                Optional<TenantSnapshotRow> snap = tenantCopyRepository.findSnapshot(tenantId);
                if (snap.isPresent() && snap.get().currentStatus() == TenantStatus.ENDED) {
                    int excluded = reconRepository.markScopeNoResponseIfExceeded(
                            tenantId, ReconRepository.SOURCE_RENTAL, properties.reconNoResponseDays(), finishedAt);
                    if (excluded > 0) {
                        reconRepository.deleteAllPendingForTenant(tenantId);
                    }
                }
            }
        });

        return state.responded;
    }

    private void reconcileResendLists(String tenantId, LocalDate batchDate, LocalDate yesterday, TenantRunState state) {
        Map<LocalDate, String> targets =
                buildCorrectionTargets(tenantId, ReconRepository.KIND_RESEND_LIST, yesterday, state);
        List<Map.Entry<LocalDate, String>> entries = List.copyOf(targets.entrySet());
        for (int i = 0; i < entries.size(); i++) {
            LocalDate targetDate = entries.get(i).getKey();
            String triggerReason = entries.get(i).getValue();
            if (reconRepository.existsBatchRun(tenantId, ReconRepository.KIND_RESEND_LIST, targetDate, batchDate)) {
                continue;
            }
            PagedFetch<DailyRentalItem> fetch = fetchAllDailyRentals(tenantId, USAGE_CORRECTED, targetDate, state);
            if (fetch.isComplete()) {
                Set<LocalDate> originalDates = new HashSet<>();
                for (DailyRentalItem item : fetch.items()) {
                    LocalDate startDate = item.startedAt().atZone(KST).toLocalDate();
                    if (!startDate.isAfter(batchDate)) {
                        originalDates.add(startDate);
                    }
                }
                Instant now = clock.instant();
                transactionTemplate.executeWithoutResult(status -> {
                    for (LocalDate origDate : originalDates) {
                        reconRepository.upsertCorrectionPending(
                                tenantId,
                                ReconRepository.KIND_RENTAL,
                                origDate,
                                ReconRepository.TRIGGER_CORRECTION_RESEND,
                                now);
                    }
                    reconRepository.insertDoneRunIfAbsent(
                            tenantId,
                            ReconRepository.KIND_RESEND_LIST,
                            targetDate,
                            batchDate,
                            triggerReason,
                            fetch.requireTotalCount(),
                            fetch.items().size(),
                            fetch.items().size(),
                            false,
                            now);
                    reconRepository.deletePending(tenantId, ReconRepository.KIND_RESEND_LIST, targetDate);
                });
            } else {
                Instant now = clock.instant();
                int failedIndex = i;
                transactionTemplate.executeWithoutResult(status -> {
                    reconRepository.insertFailedRunIfAbsent(
                            tenantId,
                            ReconRepository.KIND_RESEND_LIST,
                            targetDate,
                            batchDate,
                            triggerReason,
                            fetch.totalCount(),
                            fetch.fetchedCountOrNull(),
                            fetch.requireFailReason(),
                            now);
                    reconRepository.insertPendingIfAbsent(
                            tenantId, ReconRepository.KIND_RESEND_LIST, targetDate, ReconRepository.TRIGGER_RETRY, now);
                    if (state.unavailable) {
                        for (int j = failedIndex + 1; j < entries.size(); j++) {
                            LocalDate remainingDate = entries.get(j).getKey();
                            String remainingReason = entries.get(j).getValue();
                            reconRepository.insertFailedRunIfAbsent(
                                    tenantId,
                                    ReconRepository.KIND_RESEND_LIST,
                                    remainingDate,
                                    batchDate,
                                    remainingReason,
                                    null,
                                    null,
                                    ReconRepository.FAIL_NO_RESPONSE,
                                    now);
                            reconRepository.insertPendingIfAbsent(
                                    tenantId,
                                    ReconRepository.KIND_RESEND_LIST,
                                    remainingDate,
                                    ReconRepository.TRIGGER_RETRY,
                                    now);
                        }
                    }
                });
                if (state.unavailable) {
                    return;
                }
            }
        }
    }

    private void reconcileUnusedLists(
            String tenantId,
            LocalDate batchDate,
            LocalDate yesterday,
            TenantRunState state,
            Map<LocalDate, Set<String>> unusedFixRentalIdsByDate) {
        Map<LocalDate, String> targets =
                buildCorrectionTargets(tenantId, ReconRepository.KIND_UNUSED_LIST, yesterday, state);
        List<Map.Entry<LocalDate, String>> entries = List.copyOf(targets.entrySet());
        for (int i = 0; i < entries.size(); i++) {
            LocalDate targetDate = entries.get(i).getKey();
            String triggerReason = entries.get(i).getValue();
            if (reconRepository.existsBatchRun(tenantId, ReconRepository.KIND_UNUSED_LIST, targetDate, batchDate)) {
                continue;
            }
            PagedFetch<UnusedFixItem> fetch = fetchAllUnusedFixes(tenantId, targetDate, state);
            if (fetch.isComplete()) {
                Set<LocalDate> originalDates = new HashSet<>();
                for (UnusedFixItem item : fetch.items()) {
                    if (!item.originalStartDate().isAfter(batchDate)) {
                        originalDates.add(item.originalStartDate());
                        unusedFixRentalIdsByDate
                                .computeIfAbsent(item.originalStartDate(), k -> new HashSet<>())
                                .add(item.rentalId());
                    }
                }
                Instant now = clock.instant();
                transactionTemplate.executeWithoutResult(status -> {
                    for (LocalDate origDate : originalDates) {
                        reconRepository.upsertCorrectionPending(
                                tenantId,
                                ReconRepository.KIND_RENTAL,
                                origDate,
                                ReconRepository.TRIGGER_UNUSED_CORRECTION,
                                now);
                    }
                    reconRepository.insertDoneRunIfAbsent(
                            tenantId,
                            ReconRepository.KIND_UNUSED_LIST,
                            targetDate,
                            batchDate,
                            triggerReason,
                            fetch.requireTotalCount(),
                            fetch.items().size(),
                            fetch.items().size(),
                            false,
                            now);
                    reconRepository.deletePending(tenantId, ReconRepository.KIND_UNUSED_LIST, targetDate);
                });
            } else {
                Instant now = clock.instant();
                int failedIndex = i;
                transactionTemplate.executeWithoutResult(status -> {
                    reconRepository.insertFailedRunIfAbsent(
                            tenantId,
                            ReconRepository.KIND_UNUSED_LIST,
                            targetDate,
                            batchDate,
                            triggerReason,
                            fetch.totalCount(),
                            fetch.fetchedCountOrNull(),
                            fetch.requireFailReason(),
                            now);
                    reconRepository.insertPendingIfAbsent(
                            tenantId, ReconRepository.KIND_UNUSED_LIST, targetDate, ReconRepository.TRIGGER_RETRY, now);
                    if (state.unavailable) {
                        for (int j = failedIndex + 1; j < entries.size(); j++) {
                            LocalDate remainingDate = entries.get(j).getKey();
                            String remainingReason = entries.get(j).getValue();
                            reconRepository.insertFailedRunIfAbsent(
                                    tenantId,
                                    ReconRepository.KIND_UNUSED_LIST,
                                    remainingDate,
                                    batchDate,
                                    remainingReason,
                                    null,
                                    null,
                                    ReconRepository.FAIL_NO_RESPONSE,
                                    now);
                            reconRepository.insertPendingIfAbsent(
                                    tenantId,
                                    ReconRepository.KIND_UNUSED_LIST,
                                    remainingDate,
                                    ReconRepository.TRIGGER_RETRY,
                                    now);
                        }
                    }
                });
                if (state.unavailable) {
                    return;
                }
            }
        }
    }

    private void recordSkippedCorrectionPending(
            String tenantId, String reconKind, LocalDate batchDate, LocalDate yesterday, TenantRunState state) {
        Map<LocalDate, String> targets = buildCorrectionTargets(tenantId, reconKind, yesterday, state);
        Instant now = clock.instant();
        transactionTemplate.executeWithoutResult(status -> {
            for (Map.Entry<LocalDate, String> entry : targets.entrySet()) {
                LocalDate targetDate = entry.getKey();
                if (reconRepository.existsBatchRun(tenantId, reconKind, targetDate, batchDate)) {
                    continue;
                }
                reconRepository.insertFailedRunIfAbsent(
                        tenantId,
                        reconKind,
                        targetDate,
                        batchDate,
                        entry.getValue(),
                        null,
                        null,
                        ReconRepository.FAIL_NO_RESPONSE,
                        now);
                reconRepository.insertPendingIfAbsent(
                        tenantId, reconKind, targetDate, ReconRepository.TRIGGER_RETRY, now);
            }
        });
    }

    private void recordSkippedRentalTargets(
            String tenantId, LocalDate batchDate, LocalDate yesterday, TenantRunState state) {
        Map<LocalDate, String> targets = buildRentalTargets(tenantId, batchDate, yesterday, state);
        Instant now = clock.instant();
        transactionTemplate.executeWithoutResult(status -> {
            for (Map.Entry<LocalDate, String> entry : targets.entrySet()) {
                LocalDate targetDate = entry.getKey();
                if (reconRepository.existsBatchRun(tenantId, ReconRepository.KIND_RENTAL, targetDate, batchDate)) {
                    continue;
                }
                reconRepository.insertFailedRunIfAbsent(
                        tenantId,
                        ReconRepository.KIND_RENTAL,
                        targetDate,
                        batchDate,
                        entry.getValue(),
                        null,
                        null,
                        ReconRepository.FAIL_NO_RESPONSE,
                        now);
                reconRepository.insertPendingIfAbsent(
                        tenantId, ReconRepository.KIND_RENTAL, targetDate, ReconRepository.TRIGGER_RETRY, now);
            }
        });
    }

    private Map<LocalDate, String> buildRentalTargets(
            String tenantId, LocalDate batchDate, LocalDate yesterday, TenantRunState state) {
        TreeMap<LocalDate, String> targets = new TreeMap<>();
        LocalDate windowEnd = state.effectiveEndDate(yesterday);
        LocalDate windowStart = windowEnd.minusDays(properties.reconWindowDays() - 1L);
        for (LocalDate date = windowStart; !date.isAfter(windowEnd); date = date.plusDays(1)) {
            targets.put(date, ReconRepository.TRIGGER_DAILY);
        }
        for (ReconPendingRow pending : reconRepository.findPending(tenantId, ReconRepository.KIND_RENTAL)) {
            if (!pending.targetDate().isAfter(batchDate)) {
                targets.put(pending.targetDate(), pending.pendingReason());
            }
        }
        return targets;
    }

    private void reconcileRentalCountsAndRebuilds(
            String tenantId,
            LocalDate batchDate,
            LocalDate yesterday,
            TenantRunState state,
            Map<LocalDate, Set<String>> unusedFixRentalIdsByDate) {
        Map<LocalDate, String> targets = buildRentalTargets(tenantId, batchDate, yesterday, state);

        List<LocalDate> datesToRun = new ArrayList<>();
        for (LocalDate date : targets.keySet()) {
            if (!reconRepository.existsBatchRun(tenantId, ReconRepository.KIND_RENTAL, date, batchDate)) {
                datesToRun.add(date);
            }
        }
        if (datesToRun.isEmpty()) {
            return;
        }

        for (List<LocalDate> chunk : chunkDates(datesToRun)) {
            LocalDate from = chunk.getFirst();
            LocalDate to = chunk.getLast();
            FetchResult<DailyRentalCountsPage> countsResult =
                    regionalRentalPort.fetchDailyRentalCounts(tenantId, from, to);

            if (!countsResult.isOk()) {
                if (countsResult.isUnavailable()) {
                    state.unavailable = true;
                }
                Instant now = clock.instant();
                transactionTemplate.executeWithoutResult(status -> {
                    for (LocalDate targetDate : chunk) {
                        String triggerReason = targets.getOrDefault(targetDate, ReconRepository.TRIGGER_DAILY);
                        reconRepository.insertFailedRunIfAbsent(
                                tenantId,
                                ReconRepository.KIND_RENTAL,
                                targetDate,
                                batchDate,
                                triggerReason,
                                null,
                                null,
                                ReconRepository.FAIL_NO_RESPONSE,
                                now);
                        reconRepository.insertPendingIfAbsent(
                                tenantId, ReconRepository.KIND_RENTAL, targetDate, ReconRepository.TRIGGER_RETRY, now);
                    }
                });
                if (state.unavailable) {
                    return;
                }
                continue;
            }

            DailyRentalCountsPage countsPage = Objects.requireNonNull(countsResult.body());
            state.responded = true;
            recordClosingIfPresent(tenantId, countsPage.reconClosed(), countsPage.reconClosedDate(), state);

            for (LocalDate targetDate : chunk) {
                String triggerReason = targets.getOrDefault(targetDate, ReconRepository.TRIGGER_DAILY);
                int sourceCount = countsPage.endedCounts().getOrDefault(targetDate, 0);
                int localCount = usageAggregateRepository.findDailyRentalCount(tenantId, targetDate);
                boolean forceRebuild = isForceRebuildReason(triggerReason);

                if (!forceRebuild && sourceCount == localCount) {
                    Instant now = clock.instant();
                    transactionTemplate.executeWithoutResult(status -> {
                        reconRepository.insertDoneRunIfAbsent(
                                tenantId,
                                ReconRepository.KIND_RENTAL,
                                targetDate,
                                batchDate,
                                triggerReason,
                                sourceCount,
                                localCount,
                                localCount,
                                false,
                                now);
                        reconRepository.deletePending(tenantId, ReconRepository.KIND_RENTAL, targetDate);
                    });
                    state.recordDoneDate(targetDate);
                } else {
                    rebuildRentalDate(
                            tenantId,
                            targetDate,
                            batchDate,
                            triggerReason,
                            localCount,
                            unusedFixRentalIdsByDate.getOrDefault(targetDate, Set.of()),
                            state);
                    if (state.unavailable) {
                        return;
                    }
                }
            }
        }
    }

    private void rebuildRentalDate(
            String tenantId,
            LocalDate targetDate,
            LocalDate batchDate,
            String triggerReason,
            int localCount,
            Set<String> extraUnusedRentalIds,
            TenantRunState state) {
        Instant holdNow = clock.instant();
        Instant holdExpiresAt = holdNow.plus(properties.reconHoldMinutes(), ChronoUnit.MINUTES);
        Optional<Long> reconIdOpt = transactionTemplate.execute(status -> {
            reconRepository.expireStaleRebuildHold(tenantId, targetDate, holdNow);
            Optional<Long> started =
                    reconRepository.tryStartRebuildHold(tenantId, targetDate, batchDate, triggerReason, holdExpiresAt);
            if (started.isPresent()) {
                reconRepository.insertPendingIfAbsent(
                        tenantId, ReconRepository.KIND_RENTAL, targetDate, ReconRepository.TRIGGER_RETRY, holdNow);
            }
            return started;
        });
        if (reconIdOpt == null || reconIdOpt.isEmpty()) {
            return;
        }
        long reconId = reconIdOpt.get();

        PagedFetch<DailyRentalItem> fetch = fetchAllDailyRentals(tenantId, USAGE_RECOUNT, targetDate, state);
        if (!fetch.isComplete()) {
            Instant now = clock.instant();
            transactionTemplate.executeWithoutResult(status -> {
                reconRepository.failRebuildRun(reconId, fetch.totalCount(), localCount, fetch.requireFailReason(), now);
                reconRepository.insertPendingIfAbsent(
                        tenantId, ReconRepository.KIND_RENTAL, targetDate, ReconRepository.TRIGGER_RETRY, now);
            });
            return;
        }

        // 중복 대여 번호 방지 및 익명 키 계산은 DB 잠금 밖에서 선행
        Map<String, DailyRentalItem> dedupedByRentalId = new LinkedHashMap<>();
        for (DailyRentalItem item : fetch.items()) {
            dedupedByRentalId.put(item.rentalId(), item);
        }

        LocalDate oldestRetainedDate = batchDate.minusMonths(properties.uniqueUserRetentionMonths());
        boolean retentionExpired = targetDate.isBefore(oldestRetainedDate);
        int validCount = 0;
        int withdrawnValidCount = 0;
        Set<ByteBuffer> allPresentAnonKeys = new HashSet<>();
        Map<ByteBuffer, byte[]> validAnonKeys = new LinkedHashMap<>();
        for (DailyRentalItem item : dedupedByRentalId.values()) {
            String userId = item.userId();
            byte[] hashedKey = null;
            if (!retentionExpired && userId != null) {
                // D-STT-22 1단계: isNoCharge가 참인 대여까지 포함해 비교용 익명 키를 계산한다.
                hashedKey = anonKeyHasher.hash(userId);
                allPresentAnonKeys.add(ByteBuffer.wrap(hashedKey));
            }
            if (!item.noCharge()) {
                validCount++;
                if (userId == null) {
                    withdrawnValidCount++;
                } else if (hashedKey != null) {
                    validAnonKeys.putIfAbsent(ByteBuffer.wrap(hashedKey), hashedKey);
                }
            }
        }

        int finalValidCount = validCount;
        int finalWithdrawnValidCount = withdrawnValidCount;
        Instant now = clock.instant();
        Boolean committed = transactionTemplate.execute(status -> {
            DailyLockRow locked = usageAggregateRepository.lockOrCreateDaily(tenantId, targetDate, now);
            int beforeCount = locked.rentalCount();
            int updated = reconRepository.completeRebuildRun(
                    reconId, finalValidCount, beforeCount, finalValidCount, true, now);
            if (updated == 0) {
                // 만료 해제(HOLD_EXPIRED)된 재구성은 뒤늦게 덮어쓰지 않는다(D-STT-16)
                return false;
            }

            for (DailyRentalItem item : dedupedByRentalId.values()) {
                usageAggregateRepository.upsertReflectedRentalForRecon(
                        item.rentalId(), tenantId, targetDate, !item.noCharge(), reconId);
            }
            for (String unusedRentalId : extraUnusedRentalIds) {
                if (!dedupedByRentalId.containsKey(unusedRentalId)) {
                    usageAggregateRepository.upsertReflectedRentalForRecon(
                            unusedRentalId, tenantId, targetDate, false, reconId);
                }
            }
            usageAggregateRepository.markUnconfirmedRentalsUncounted(tenantId, targetDate, reconId);
            int afterCount = usageAggregateRepository.countCountedReflectedRentals(tenantId, targetDate);

            Integer newUniqueUsers = null;
            if (retentionExpired) {
                usageAggregateRepository.deleteDailyUsersForDate(tenantId, targetDate);
            } else {
                // D-STT-22 3~4단계: 목록에 나오지 않는 기존 키를 anon_key 순서로 탈퇴 유효 대여 수까지만 남기고 유효 대여 키를 반영한다.
                List<byte[]> keptWithdrawnKeys = new ArrayList<>();
                if (finalWithdrawnValidCount > 0) {
                    List<byte[]> existingKeys = usageAggregateRepository.findDailyUsersOrdered(tenantId, targetDate);
                    for (byte[] existingKey : existingKeys) {
                        if (!allPresentAnonKeys.contains(ByteBuffer.wrap(existingKey))) {
                            keptWithdrawnKeys.add(existingKey);
                            if (keptWithdrawnKeys.size() == finalWithdrawnValidCount) {
                                break;
                            }
                        }
                    }
                }
                usageAggregateRepository.deleteDailyUsersForDate(tenantId, targetDate);
                for (byte[] keptKey : keptWithdrawnKeys) {
                    usageAggregateRepository.insertDailyUserIfAbsent(tenantId, targetDate, keptKey);
                }
                for (byte[] anonKey : validAnonKeys.values()) {
                    usageAggregateRepository.insertDailyUserIfAbsent(tenantId, targetDate, anonKey);
                }
                newUniqueUsers = keptWithdrawnKeys.size() + validAnonKeys.size();
            }
            usageAggregateRepository.overwriteUsageDaily(tenantId, targetDate, afterCount, newUniqueUsers, now);
            reconRepository.deletePending(tenantId, ReconRepository.KIND_RENTAL, targetDate);
            return true;
        });

        if (Boolean.TRUE.equals(committed)) {
            state.recordDoneDate(targetDate);
        }
    }

    private PagedFetch<DailyRentalItem> fetchAllDailyRentals(
            String tenantId, String usage, LocalDate targetDate, TenantRunState state) {
        List<DailyRentalItem> collected = new ArrayList<>();
        Set<String> seenCursors = new HashSet<>();
        String cursor = null;
        Integer expectedTotal = null;

        for (int pageNo = 0; pageNo < MAX_PAGES; pageNo++) {
            FetchResult<DailyRentalsPage> result = regionalRentalPort.fetchDailyRentals(
                    tenantId, usage, targetDate, cursor, properties.rentalPageSize());
            if (!result.isOk()) {
                if (pageNo == 0 && result.isUnavailable()) {
                    state.unavailable = true;
                    return PagedFetch.failed(ReconRepository.FAIL_NO_RESPONSE, expectedTotal, null);
                }
                if (pageNo > 0) {
                    return PagedFetch.failed(ReconRepository.FAIL_PARTIAL_LIST, expectedTotal, collected.size());
                }
                return PagedFetch.failed(ReconRepository.FAIL_NO_RESPONSE, expectedTotal, null);
            }

            DailyRentalsPage page = Objects.requireNonNull(result.body());
            state.responded = true;
            recordClosingIfPresent(tenantId, page.reconClosed(), page.reconClosedDate(), state);

            if (expectedTotal == null) {
                expectedTotal = page.totalCount();
            } else if (expectedTotal != page.totalCount()) {
                return PagedFetch.failed(ReconRepository.FAIL_COUNT_MISMATCH, expectedTotal, collected.size());
            }

            collected.addAll(page.items());
            String nextCursor = page.nextCursor();
            if (nextCursor == null) {
                long uniqueCount = collected.stream()
                        .map(DailyRentalItem::rentalId)
                        .distinct()
                        .count();
                if (collected.size() != expectedTotal || uniqueCount != expectedTotal) {
                    return PagedFetch.failed(ReconRepository.FAIL_COUNT_MISMATCH, expectedTotal, collected.size());
                }
                return PagedFetch.complete(expectedTotal, List.copyOf(collected));
            }
            if (!seenCursors.add(nextCursor)) {
                return PagedFetch.failed(ReconRepository.FAIL_PARTIAL_LIST, expectedTotal, collected.size());
            }
            cursor = nextCursor;
        }
        return PagedFetch.failed(ReconRepository.FAIL_PARTIAL_LIST, expectedTotal, collected.size());
    }

    private PagedFetch<UnusedFixItem> fetchAllUnusedFixes(String tenantId, LocalDate targetDate, TenantRunState state) {
        List<UnusedFixItem> collected = new ArrayList<>();
        Set<String> seenCursors = new HashSet<>();
        String cursor = null;
        Integer expectedTotal = null;

        for (int pageNo = 0; pageNo < MAX_PAGES; pageNo++) {
            FetchResult<UnusedFixesPage> result =
                    regionalRentalPort.fetchUnusedFixes(tenantId, targetDate, cursor, properties.rentalPageSize());
            if (!result.isOk()) {
                if (pageNo == 0 && result.isUnavailable()) {
                    state.unavailable = true;
                    return PagedFetch.failed(ReconRepository.FAIL_NO_RESPONSE, expectedTotal, null);
                }
                if (pageNo > 0) {
                    return PagedFetch.failed(ReconRepository.FAIL_PARTIAL_LIST, expectedTotal, collected.size());
                }
                return PagedFetch.failed(ReconRepository.FAIL_NO_RESPONSE, expectedTotal, null);
            }

            UnusedFixesPage page = Objects.requireNonNull(result.body());
            state.responded = true;
            recordClosingIfPresent(tenantId, page.reconClosed(), page.reconClosedDate(), state);

            if (expectedTotal == null) {
                expectedTotal = page.totalCount();
            } else if (expectedTotal != page.totalCount()) {
                return PagedFetch.failed(ReconRepository.FAIL_COUNT_MISMATCH, expectedTotal, collected.size());
            }

            collected.addAll(page.items());
            String nextCursor = page.nextCursor();
            if (nextCursor == null) {
                long uniqueCount = collected.stream()
                        .map(UnusedFixItem::rentalId)
                        .distinct()
                        .count();
                if (collected.size() != expectedTotal || uniqueCount != expectedTotal) {
                    return PagedFetch.failed(ReconRepository.FAIL_COUNT_MISMATCH, expectedTotal, collected.size());
                }
                return PagedFetch.complete(expectedTotal, List.copyOf(collected));
            }
            if (!seenCursors.add(nextCursor)) {
                return PagedFetch.failed(ReconRepository.FAIL_PARTIAL_LIST, expectedTotal, collected.size());
            }
            cursor = nextCursor;
        }
        return PagedFetch.failed(ReconRepository.FAIL_PARTIAL_LIST, expectedTotal, collected.size());
    }

    private void recordClosingIfPresent(
            String tenantId, boolean reconClosed, @Nullable LocalDate reconClosedDate, TenantRunState state) {
        if (!reconClosed || reconClosedDate == null) {
            return;
        }
        if (state.closingDate == null || reconClosedDate.isAfter(state.closingDate)) {
            state.closingDate = reconClosedDate;
            transactionTemplate.executeWithoutResult(status ->
                    reconRepository.recordClosingDate(tenantId, ReconRepository.SOURCE_RENTAL, reconClosedDate));
        }
    }

    private Map<LocalDate, String> buildCorrectionTargets(
            String tenantId, String reconKind, LocalDate yesterday, TenantRunState state) {
        TreeMap<LocalDate, String> targets = new TreeMap<>();
        LocalDate endDate = state.effectiveEndDate(yesterday);
        Optional<LocalDate> maxTargetOpt = reconRepository.findMaxTargetDate(tenantId, reconKind);
        if (maxTargetOpt.isPresent() && maxTargetOpt.get().isBefore(endDate)) {
            LocalDate earliestAllowed = endDate.minusDays(MAX_CORRECTION_BACKFILL_DAYS - 1L);
            LocalDate startDate = maxTargetOpt.get().plusDays(1);
            if (startDate.isBefore(earliestAllowed)) {
                startDate = earliestAllowed;
            }
            for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
                targets.put(date, ReconRepository.TRIGGER_DAILY);
            }
        }
        targets.put(endDate, ReconRepository.TRIGGER_DAILY);
        for (ReconPendingRow pending : reconRepository.findPending(tenantId, reconKind)) {
            targets.put(pending.targetDate(), pending.pendingReason());
        }
        return targets;
    }

    private void purgeExpiredData(LocalDate batchDate) {
        LocalDate dailyUserCutoff = batchDate.minusMonths(properties.uniqueUserRetentionMonths());
        LocalDate reflectedRentalCutoff = batchDate.minusDays(properties.reflectedRentalRetentionDays());
        LocalDate reconRunCutoff = batchDate.minusDays(properties.reconRunRetentionDays());

        transactionTemplate.executeWithoutResult(status -> {
            int purgedUsers = usageAggregateRepository.purgeExpiredDailyUsers(dailyUserCutoff);
            int purgedRentals = usageAggregateRepository.purgeExpiredReflectedRentals(reflectedRentalCutoff);
            int purgedRuns = reconRepository.purgeExpiredReconRuns(reconRunCutoff);
            log.info(
                    "F-STT-04 보관 기간 정리 완료: dailyUser={}, reflectedRental={}, reconRun={}",
                    purgedUsers,
                    purgedRentals,
                    purgedRuns);
        });
    }

    private static boolean isForceRebuildReason(String triggerReason) {
        return ReconRepository.TRIGGER_CORRECTION_RESEND.equals(triggerReason)
                || ReconRepository.TRIGGER_UNUSED_CORRECTION.equals(triggerReason)
                || ReconRepository.TRIGGER_LATE_EVENT.equals(triggerReason);
    }

    private static List<List<LocalDate>> chunkDates(List<LocalDate> sortedDates) {
        List<List<LocalDate>> chunks = new ArrayList<>();
        List<LocalDate> current = new ArrayList<>();
        LocalDate chunkStart = null;
        for (LocalDate date : sortedDates) {
            if (chunkStart == null || ChronoUnit.DAYS.between(chunkStart, date) >= MAX_COUNT_CHUNK_DAYS) {
                if (!current.isEmpty()) {
                    chunks.add(List.copyOf(current));
                }
                current = new ArrayList<>();
                chunkStart = date;
            }
            current.add(date);
        }
        if (!current.isEmpty()) {
            chunks.add(List.copyOf(current));
        }
        return chunks;
    }

    private static final class TenantRunState {
        boolean responded;
        boolean unavailable;

        @Nullable
        LocalDate closingDate;

        @Nullable
        LocalDate maxDoneDate;

        TenantRunState(@Nullable LocalDate closingDate) {
            this.closingDate = closingDate;
        }

        LocalDate effectiveEndDate(LocalDate yesterday) {
            return (closingDate != null && closingDate.isBefore(yesterday)) ? closingDate : yesterday;
        }

        void recordDoneDate(LocalDate date) {
            if (maxDoneDate == null || date.isAfter(maxDoneDate)) {
                maxDoneDate = date;
            }
        }
    }

    private record PagedFetch<T>(
            boolean complete,
            @Nullable Integer totalCount,
            List<T> items,
            @Nullable Integer fetchedCountOrNull,
            @Nullable String failReason) {
        static <T> PagedFetch<T> complete(int totalCount, List<T> items) {
            return new PagedFetch<>(true, totalCount, items, items.size(), null);
        }

        static <T> PagedFetch<T> failed(
                String failReason, @Nullable Integer totalCount, @Nullable Integer fetchedCountOrNull) {
            return new PagedFetch<>(false, totalCount, List.of(), fetchedCountOrNull, failReason);
        }

        boolean isComplete() {
            return complete;
        }

        int requireTotalCount() {
            return Objects.requireNonNull(totalCount);
        }

        String requireFailReason() {
            return Objects.requireNonNull(failReason);
        }
    }
}
