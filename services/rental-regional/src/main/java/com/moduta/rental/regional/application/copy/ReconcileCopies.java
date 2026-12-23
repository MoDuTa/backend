package com.moduta.rental.regional.application.copy;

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
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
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
    /** 바뀐 건수가 이 비율(%)을 넘으면 운영 경보를 요청한다. */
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
    private final Clock clock;

    /** 대조하면서 센 수. 도중에 실패해도 그때까지 바꾼 수가 남는다. */
    private static final class Tally {
        /** 바꾼 수 */
        private int changed;
        /** 원본에 있는 수 */
        private int total;

        boolean isLarge() {
            return (long) changed * 100 > (long) total * ALERT_PERCENT;
        }
    }

    /** 대조할 때가 된 사본을 모두 대조한다. 한 원본이 실패해도 나머지를 계속한다. */
    public void execute() {
        for (CopyTarget target : CopyTarget.values()) {
            OffsetDateTime startedAt = now();
            ReconcileSlot slot = schedule.current(target, startedAt);
            if (logs.claimIfOpen(slot, startedAt, RETRY_AFTER) == 1) {
                reconcile(slot, startedAt);
            }
        }
    }

    private void reconcile(ReconcileSlot slot, OffsetDateTime startedAt) {
        Tally tally = new Tally();
        try {
            compareAndApply(slot.target(), tally);
            transaction.executeWithoutResult(status -> {
                if (logs.finishIfOpen(slot, tally.changed, now()) == 1) {
                    alertIfLarge(slot.target(), tally, startedAt);
                }
            });
        } catch (RuntimeException e) {
            log.warn("사본 대조 실패. 지금 사본을 그대로 쓰고 다시 합니다: {}", slot, e);
            // 다시 하는 대조는 이미 바꾼 것을 세지 않는다. 여기서 알리지 않으면 크게 어긋났던 것이 묻힌다
            transaction.executeWithoutResult(status -> alertIfLarge(slot.target(), tally, startedAt));
        }
    }

    private void alertIfLarge(CopyTarget target, Tally tally, OffsetDateTime startedAt) {
        // 정책과 지자체 상태는 대상이 하나라 비율로 볼 것이 없다
        boolean isAlertTarget = target == CopyTarget.BIKE || target == CopyTarget.STATION;
        if (isAlertTarget && tally.isLarge()) {
            opsAlerts.requestCopyDiffLarge(target, tally.changed, tally.total, startedAt, now());
        }
    }

    private void compareAndApply(CopyTarget target, Tally tally) {
        switch (target) {
            case BIKE ->
                compareVersions(
                        bikePort::listVersions,
                        bikes.findVersions(),
                        bikePort::getSnapshots,
                        applyBikeChange::execute,
                        tally);
            case STATION ->
                compareVersions(
                        stationPort::listVersions,
                        stations.findVersions(),
                        stationPort::getSnapshots,
                        station -> applyStationChange.execute(station, false),
                        tally);
            case POLICY -> comparePolicy(tally);
            case TENANT -> count(applyTenantStatus.execute(tenantPort.getStatus(null)), tally);
        }
    }

    private void comparePolicy(Tally tally) {
        if (policyPort.getLastChangeNo() > policies.findLastChangeSeq()) {
            count(restorePolicyCopy.execute(), tally);
        } else {
            policies.markChecked(now());
        }
    }

    /** 사본에 없거나 버전이 낮은 것만 상세를 받아 반영한다. 원본의 버전을 끝까지 읽은 뒤에 바꾼다. */
    private static <T> void compareVersions(
            Function<@Nullable String, VersionPage> source,
            Map<String, Long> copied,
            Function<List<String>, List<T>> getSnapshots,
            Predicate<T> apply,
            Tally tally) {
        Map<String, Long> versions = readAll(source);
        tally.total = versions.size();
        List<String> stale = versions.entrySet().stream()
                .filter(entry -> copied.getOrDefault(entry.getKey(), 0L) < entry.getValue())
                .map(Map.Entry::getKey)
                .toList();
        for (int from = 0; from < stale.size(); from += SNAPSHOT_COUNT) {
            List<String> ids = stale.subList(from, Math.min(stale.size(), from + SNAPSHOT_COUNT));
            getSnapshots.apply(ids).forEach(snapshot -> count(apply.test(snapshot), tally));
        }
    }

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

    private static void count(boolean isChanged, Tally tally) {
        if (isChanged) {
            tally.changed++;
        }
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }
}
