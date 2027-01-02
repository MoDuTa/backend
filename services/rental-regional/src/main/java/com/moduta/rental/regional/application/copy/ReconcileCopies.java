package com.moduta.rental.regional.application.copy;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.OpsAlertEventPort;
import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.application.port.SnapshotBatch;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.application.port.VersionPage;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.copy.CopyReconcileLogRepository;
import com.moduta.rental.regional.domain.copy.CopyTarget;
import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.copy.ReconcileSchedule;
import com.moduta.rental.regional.domain.copy.ReconcileSlot;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-26 사본 갱신·대조(3·4단계, E2~E4). 하루 한 번(정책은 1시간마다(안)) 원본과 비교해 놓친 이벤트를 채운다.
 *
 * <p>원본을 트랜잭션 밖에서 부른다. 받은 값은 이벤트와 같은 기능으로 한 건씩 반영하므로 도중에 멈추거나 두 pod가 함께 돌아도 결과가 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReconcileCopies {

    /** 한 번에 물을 상세의 수. 두 서비스 모두 500건까지 받지만, bike는 번호를 주소에 넣어 보내 길이가 헤더 한도(8KB)에 가까워지므로 줄인다. */
    static final int SNAPSHOT_COUNT = 200;

    private static final Duration RETRY_AFTER = Duration.ofHours(1);
    /** 원본과 다른 건수가 이 비율(%)을 넘고 {@link #ALERT_MIN_COUNT} 이상이면 운영 경보를 요청한다. */
    private static final int ALERT_PERCENT = 1;

    /** 작은 지자체에서 아직 도착하지 않은 이벤트 한두 건으로 경보하지 않게 한다. */
    private static final int ALERT_MIN_COUNT = 5;
    /** 이 시간 동안 한 번도 끝내지 못하면 운영 경보를 요청한다. */
    private static final Duration ALERT_AFTER = Duration.ofHours(3);

    private final CopyReconcileLogRepository logs;
    private final ReconcileSchedule schedule;
    private final BikeCopyRepository bikes;
    private final StationCopyRepository stations;
    private final PolicyCopyRepository policies;
    private final BikePort bikePort;
    private final StationPort stationPort;
    private final PolicyPort policyPort;
    private final TenantPort tenantPort;
    private final ApplyBikeChange applyBikeChange;
    private final ApplyStationChange applyStationChange;
    private final RestorePolicyCopy restorePolicyCopy;
    private final ApplyTenantStatus applyTenantStatus;
    private final OpsAlertEventPort opsAlerts;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    /** 대조할 때가 된 사본을 모두 대조한다. 한 원본이 실패해도 나머지를 계속한다. */
    public void execute() {
        for (CopyTarget target : CopyTarget.values()) {
            OffsetDateTime now = now();
            ReconcileSlot slot = logs.findLatest(schedule.current(target, now));
            logs.claimIfOpen(slot, now, RETRY_AFTER).ifPresent(firstStartedAt -> reconcile(slot, firstStartedAt));
        }
    }

    private void reconcile(ReconcileSlot slot, OffsetDateTime firstStartedAt) {
        try {
            Result result = compareAndApply(slot.target(), firstStartedAt);
            if (result.rejectedCount() == 0) {
                logs.finishIfOpen(slot, result.changedCount(), now());
                return;
            }
            log.warn("원본이 준 값 {}건이 계약과 달라 나머지만 반영하고 다시 합니다: {}", result.rejectedCount(), slot);
        } catch (RuntimeException e) {
            log.warn("사본 대조 실패. 지금 사본을 그대로 쓰고 다시 합니다: {}", slot, e);
        }
        alertIfKeepsFailing(slot.target());
    }

    /**
     * 대조 한 번의 결과
     *
     * @param changedCount 바꾼 건수
     * @param rejectedCount 원본이 준 값이 계약과 달라 반영하지 못한 건수
     */
    private record Result(int changedCount, int rejectedCount) {}

    private Result compareAndApply(CopyTarget target, OffsetDateTime firstStartedAt) {
        return switch (target) {
            case BIKE -> {
                VersionPage source = readAll(bikePort::listVersions);
                List<String> stale = findStale(target, source.versions(), bikes.findVersions(), firstStartedAt);
                yield apply(source, stale, bikePort::getSnapshots, applyBikeChange::execute);
            }
            case STATION -> {
                VersionPage source = readAll(stationPort::listVersions);
                List<String> stale = findStale(target, source.versions(), stations.findVersions(), firstStartedAt);
                yield apply(
                        source,
                        stale,
                        stationPort::getSnapshots,
                        station -> applyStationChange.execute(station, false).isApplied());
            }
            case POLICY -> new Result(comparePolicy() ? 1 : 0, 0);
            case TENANT -> new Result(applyTenantStatus.execute(tenantPort.getStatus(null)) ? 1 : 0, 0);
        };
    }

    private boolean comparePolicy() {
        if (policyPort.getLastChangeNo() > policies.findLastChangeSeq()) {
            return restorePolicyCopy.execute();
        }
        policies.markChecked(now());
        return false;
    }

    /** 사본에 없거나 버전이 낮은 번호. 처음 채우는 대조가 아닌데 지나치게 많으면 알린다. */
    private List<String> findStale(
            CopyTarget target, Map<String, Long> versions, Map<String, Long> copied, OffsetDateTime firstStartedAt) {
        List<String> stale = versions.entrySet().stream()
                .filter(entry -> copied.getOrDefault(entry.getKey(), 0L) < entry.getValue())
                .map(Map.Entry::getKey)
                .toList();
        if (!copied.isEmpty() || logs.hasFinished(target)) {
            alertIfLarge(target, stale.size(), versions.size(), firstStartedAt);
        }
        return stale;
    }

    /** 사본을 바꾸기 전에 알린다. 바꾸다가 멈추면 다시 할 때 이미 바꾼 것을 셀 수 없다. */
    private void alertIfLarge(CopyTarget target, int staleCount, int totalCount, OffsetDateTime firstStartedAt) {
        if (staleCount >= ALERT_MIN_COUNT && (long) staleCount * 100 > (long) totalCount * ALERT_PERCENT) {
            log.error("사본이 원본과 많이 달라 운영 경보를 요청합니다: {} {}건 중 {}건", target, totalCount, staleCount);
            transaction.executeWithoutResult(
                    status -> opsAlerts.requestCopyDiffLarge(target, staleCount, totalCount, firstStartedAt, now()));
        }
    }

    /** 한두 번의 실패는 다시 하면 풀리므로 알리지 않는다. */
    private void alertIfKeepsFailing(CopyTarget target) {
        OffsetDateTime now = now();
        logs.findFailedSince(target)
                .filter(failedSince -> !failedSince.plus(ALERT_AFTER).isAfter(now))
                .ifPresent(failedSince -> {
                    log.error("사본 대조를 계속 끝내지 못해 운영 경보를 요청합니다: {} {}부터", target, failedSince);
                    transaction.executeWithoutResult(
                            status -> opsAlerts.requestCopySyncFailed(target, failedSince, now));
                });
    }

    /** 상세를 받아 한 건씩 반영한다. */
    private static <T> Result apply(
            VersionPage source,
            List<String> ids,
            Function<List<String>, SnapshotBatch<T>> getSnapshots,
            Predicate<T> change) {
        int changedCount = 0;
        int rejectedCount = source.rejectedCount();
        for (int from = 0; from < ids.size(); from += SNAPSHOT_COUNT) {
            List<String> part = ids.subList(from, Math.min(ids.size(), from + SNAPSHOT_COUNT));
            SnapshotBatch<T> batch = getSnapshots.apply(part);
            rejectedCount += batch.rejectedCount();
            for (T snapshot : batch.snapshots()) {
                if (change.test(snapshot)) {
                    changedCount++;
                }
            }
        }
        return new Result(changedCount, rejectedCount);
    }

    /** 원본의 버전을 끝까지 읽는다. */
    private static VersionPage readAll(Function<@Nullable String, VersionPage> source) {
        Map<String, Long> versions = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        int rejectedCount = 0;
        @Nullable String cursor = null;
        do {
            VersionPage page = source.apply(cursor);
            versions.putAll(page.versions());
            rejectedCount += page.rejectedCount();
            cursor = page.nextCursor();
            if (cursor != null && !seen.add(cursor)) {
                throw new IllegalStateException("원본이 같은 커서를 다시 보냈습니다");
            }
        } while (cursor != null);
        return new VersionPage(versions, null, rejectedCount);
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
