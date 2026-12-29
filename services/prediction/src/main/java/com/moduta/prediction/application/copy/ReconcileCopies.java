package com.moduta.prediction.application.copy;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.prediction.application.port.StationPort;
import com.moduta.prediction.application.port.TenantPort;
import com.moduta.prediction.application.port.VersionPage;
import com.moduta.prediction.domain.copy.CopySyncAttempt;
import com.moduta.prediction.domain.copy.CopySyncRunRepository;
import com.moduta.prediction.domain.copy.CopySyncSchedule;
import com.moduta.prediction.domain.copy.StationCopyRepository;
import com.moduta.prediction.domain.copy.StationSnapshot;
import com.moduta.prediction.domain.copy.TenantSyncResult;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-PRD-07 대여소 사본 대조. 하루 한 번 station·tenant와 비교해 놓친 이벤트를 채우고, 보존 기간이 지난 기록을 지운다.
 *
 * <p>원본을 트랜잭션 밖에서 부른다. 받은 값은 이벤트와 같은 기능으로 한 건씩 반영하므로 도중에 멈추거나 두 pod가 함께 돌아도 결과가 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReconcileCopies {

    /** API-STN-16이 한 번에 받는 대여소 수 */
    static final int SNAPSHOT_COUNT = 500;

    private static final Duration RETRY_AFTER = Duration.ofHours(1);

    private final CopySyncRunRepository runs;
    private final CopySyncSchedule schedule;
    private final StationCopyRepository stations;
    private final StationPort stationPort;
    private final TenantPort tenantPort;
    private final ApplyStationChange applyStationChange;
    private final ApplyTenantStatus applyTenantStatus;
    private final DeleteExpiredRecords deleteExpiredRecords;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    /** 대조할 때가 됐고 다른 pod가 맡지 않았으면 대조한다. */
    public void execute() {
        claim().ifPresent(attempt -> {
            StationSync stationSync = syncStations();
            TenantSyncResult tenantResult = syncTenant();
            int saved =
                    runs.finishIfRunning(attempt, stationSync.isDone(), stationSync.fixedCount(), tenantResult, now());
            if (saved == 0) {
                log.warn("대조가 1시간을 넘겨 이미 실패로 닫혔습니다. 반영한 사본은 그대로 둡니다: {}", attempt);
            }
            deleteExpiredRecords.execute();
        });
    }

    private Optional<CopySyncAttempt> claim() {
        OffsetDateTime now = now();
        return Objects.requireNonNull(transaction.execute(status -> {
            Optional<CopySyncAttempt> attempt = runs.claimNext(schedule.current(now), now, RETRY_AFTER);
            if (attempt.isPresent() && runs.closeAbandoned(now, RETRY_AFTER) > 0) {
                log.warn("끝나지 않은 앞 대조를 실패로 닫고 다시 합니다: {}", attempt.get());
            }
            return attempt;
        }));
    }

    /**
     * 대여소를 맞춘 결과
     *
     * @param isDone 원본과 끝까지 맞췄는지. 거짓이면 1시간 뒤 다시 한다
     * @param fixedCount 고친 대여소 수. 도중에 멈췄어도 그때까지 고친 수다
     */
    private record StationSync(boolean isDone, int fixedCount) {}

    private StationSync syncStations() {
        int fixedCount = 0;
        try {
            VersionPage source = readAllVersions();
            List<String> stale = findStale(source.versions());
            for (int from = 0; from < stale.size(); from += SNAPSHOT_COUNT) {
                List<String> part = stale.subList(from, Math.min(stale.size(), from + SNAPSHOT_COUNT));
                Set<String> requested = Set.copyOf(part);
                for (StationSnapshot station : stationPort.getSnapshots(part)) {
                    if (!requested.contains(station.stationId())) {
                        log.warn("묻지 않은 대여소가 station의 응답에 있어 반영하지 않습니다: {}", station.stationId());
                    } else if (applyStationChange.execute(station)) {
                        fixedCount++;
                    }
                }
            }
            // 응답이 아니라 사본을 다시 본다. 대조하는 사이 이벤트로 목록의 버전 이상이 된 대여소는 맞춘 것이다
            int behindCount = findStale(source.versions()).size();
            if (source.rejectedCount() == 0 && behindCount == 0) {
                return new StationSync(true, fixedCount);
            }
            log.warn(
                    "station의 버전 목록에서 계약과 다른 {}건을 뺐고, 대여소 {}곳은 목록의 버전까지 맞추지 못했습니다. 1시간 뒤 다시 합니다",
                    source.rejectedCount(),
                    behindCount);
        } catch (RuntimeException e) {
            log.warn("대여소 사본 대조 실패. 지금 사본을 그대로 쓰고 1시간 뒤 다시 합니다", e);
        }
        return new StationSync(false, fixedCount);
    }

    private TenantSyncResult syncTenant() {
        try {
            return applyTenantStatus.execute(tenantPort.getStatus()) ? TenantSyncResult.FIXED : TenantSyncResult.SAME;
        } catch (RuntimeException e) {
            log.warn("지자체 사본 대조 실패. 지금 사본을 그대로 씁니다", e);
            return TenantSyncResult.NO_RESPONSE;
        }
    }

    /** 사본에 없거나 버전이 낮은 대여소 */
    private List<String> findStale(Map<String, Long> versions) {
        Map<String, Long> copied = stations.findVersions();
        return versions.entrySet().stream()
                .filter(entry -> copied.getOrDefault(entry.getKey(), 0L) < entry.getValue())
                .map(Map.Entry::getKey)
                .toList();
    }

    private VersionPage readAllVersions() {
        Map<String, Long> versions = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        int rejectedCount = 0;
        @Nullable String cursor = null;
        do {
            VersionPage page = stationPort.listVersions(cursor);
            versions.putAll(page.versions());
            rejectedCount += page.rejectedCount();
            cursor = page.nextCursor();
            if (cursor != null && !seen.add(cursor)) {
                throw new IllegalStateException("station이 같은 커서를 다시 보냈습니다");
            }
        } while (cursor != null);
        return new VersionPage(versions, null, rejectedCount);
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
