package com.moduta.rental.regional.application.copy;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.OpsAlertEventPort;
import com.moduta.rental.regional.application.port.PolicyPort;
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
 * F-RNT-26 사본 갱신·대조(3·4단계, E2). 하루 한 번(정책은 1시간마다(안)) 원본과 비교해 놓친 이벤트를 채운다.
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
    /** 원본과 다른 건수가 이 비율(%)을 넘으면 운영 경보를 요청한다. */
    private static final int ALERT_PERCENT = 1;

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
            ReconcileSlot slot = schedule.current(target, now);
            logs.claimIfOpen(slot, now, RETRY_AFTER).ifPresent(firstStartedAt -> reconcile(slot, firstStartedAt));
        }
    }

    private void reconcile(ReconcileSlot slot, OffsetDateTime firstStartedAt) {
        try {
            int changedCount = compareAndApply(slot.target(), firstStartedAt);
            logs.finishIfOpen(slot, changedCount, now());
        } catch (RuntimeException e) {
            log.warn("사본 대조 실패. 지금 사본을 그대로 쓰고 다시 합니다: {}", slot, e);
        }
    }

    /** @return 바꾼 건수 */
    private int compareAndApply(CopyTarget target, OffsetDateTime firstStartedAt) {
        return switch (target) {
            case BIKE -> {
                Map<String, Long> versions = readAll(bikePort::listVersions);
                List<String> stale = findStale(versions, bikes.findVersions());
                alertIfLarge(target, stale.size(), versions.size(), firstStartedAt);
                yield apply(stale, bikePort::getSnapshots, applyBikeChange::execute);
            }
            case STATION -> {
                Map<String, Long> versions = readAll(stationPort::listVersions);
                List<String> stale = findStale(versions, stations.findVersions());
                alertIfLarge(target, stale.size(), versions.size(), firstStartedAt);
                yield apply(stale, stationPort::getSnapshots, station -> applyStationChange.execute(station, false));
            }
            case POLICY -> comparePolicy() ? 1 : 0;
            case TENANT -> applyTenantStatus.execute(tenantPort.getStatus(null)) ? 1 : 0;
        };
    }

    private boolean comparePolicy() {
        if (policyPort.getLastChangeNo() > policies.findLastChangeSeq()) {
            return restorePolicyCopy.execute();
        }
        policies.markChecked(now());
        return false;
    }

    /** 사본에 없거나 버전이 낮은 번호 */
    private static List<String> findStale(Map<String, Long> versions, Map<String, Long> copied) {
        return versions.entrySet().stream()
                .filter(entry -> copied.getOrDefault(entry.getKey(), 0L) < entry.getValue())
                .map(Map.Entry::getKey)
                .toList();
    }

    /** 사본을 바꾸기 전에 알린다. 바꾸다가 멈추면 다시 할 때 이미 바꾼 것을 셀 수 없다. */
    private void alertIfLarge(CopyTarget target, int staleCount, int totalCount, OffsetDateTime firstStartedAt) {
        if ((long) staleCount * 100 > (long) totalCount * ALERT_PERCENT) {
            transaction.executeWithoutResult(
                    status -> opsAlerts.requestCopyDiffLarge(target, staleCount, totalCount, firstStartedAt, now()));
        }
    }

    /** 상세를 받아 한 건씩 반영한다. */
    private static <T> int apply(List<String> ids, Function<List<String>, List<T>> getSnapshots, Predicate<T> change) {
        int changedCount = 0;
        for (int from = 0; from < ids.size(); from += SNAPSHOT_COUNT) {
            List<String> part = ids.subList(from, Math.min(ids.size(), from + SNAPSHOT_COUNT));
            for (T snapshot : getSnapshots.apply(part)) {
                if (change.test(snapshot)) {
                    changedCount++;
                }
            }
        }
        return changedCount;
    }

    /** 원본의 버전을 끝까지 읽는다. */
    private static Map<String, Long> readAll(Function<@Nullable String, VersionPage> source) {
        Map<String, Long> versions = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        @Nullable String cursor = null;
        do {
            VersionPage page = source.apply(cursor);
            versions.putAll(page.versions());
            cursor = page.nextCursor();
            if (cursor != null && !seen.add(cursor)) {
                throw new IllegalStateException("원본이 같은 커서를 다시 보냈습니다");
            }
        } while (cursor != null);
        return versions;
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
