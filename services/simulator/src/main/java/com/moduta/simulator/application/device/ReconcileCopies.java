package com.moduta.simulator.application.device;

import com.moduta.common.core.deployment.ModutaProperties;
import com.moduta.simulator.application.port.BikePort;
import com.moduta.simulator.application.port.StationPort;
import com.moduta.simulator.application.port.VersionPage;
import com.moduta.simulator.domain.copy.BikeCopyRepository;
import com.moduta.simulator.domain.copy.BikeSnapshot;
import com.moduta.simulator.domain.copy.CopySource;
import com.moduta.simulator.domain.copy.CopySync;
import com.moduta.simulator.domain.copy.CopySyncRepository;
import com.moduta.simulator.domain.copy.StationCopyRepository;
import com.moduta.simulator.domain.copy.SyncSchedule;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * F-SIM-11 자산 사본 반영(5단계, E4). 하루 한 번 원본의 버전 목록과 비교해 놓친 이벤트를 채운다.
 *
 * <p>예약한 잠금을 하지 못해 되돌린 자전거는 남기고 나머지를 모두 반영한 뒤, 그 지자체를 실패로 두어 1시간 뒤 다시 한다(E3).
 *
 * <p>원본을 트랜잭션 밖에서 부른다. 받은 값은 이벤트와 같은 기능으로 한 건씩 반영하므로 도중에 멈추거나 두 pod가 함께 돌아도 결과가 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReconcileCopies {

    private static final Duration RETRY_AFTER = Duration.ofHours(1);

    private final CopySyncRepository syncs;
    private final SyncSchedule schedule;
    private final BikeCopyRepository bikes;
    private final StationCopyRepository stations;
    private final BikePort bikePort;
    private final StationPort stationPort;
    private final SendEventsBeforeUnlink sendEventsBeforeUnlink;
    private final ApplyBikeChange applyBikeChange;
    private final ApplyStationChange applyStationChange;
    private final ModutaProperties deployment;
    private final Clock clock;

    /**
     * 배포 설정에 있고 대조할 때가 된 지자체를 모두 대조한다. 한 지자체가 실패해도 나머지를 계속한다. 철거해 설정에서 뺀 지자체는 부르지 않는다.
     *
     * <p>대조 기록을 이벤트와 상관없이 여기서 만든다. 첫 이벤트부터 놓친 지자체도 대조로 복구하기 위해서다(D-SIM-45).
     *
     * @return 이번에 맡은 대조의 수
     */
    public int execute() {
        OffsetDateTime checkedAt = now();
        deployment
                .tenants()
                .forEach(tenantId -> syncs.createIfAbsent(tenantId, schedule.nextAfter(checkedAt, tenantId)));
        int claimed = 0;
        for (CopySync sync : syncs.findDue(deployment.tenants(), checkedAt)) {
            if (syncs.claimIfDue(sync, schedule.nextAfter(now(), sync.tenantId())) == 0) {
                continue;
            }
            claimed++;
            try {
                reconcile(sync);
                syncs.markSynced(sync, now());
            } catch (RuntimeException e) {
                log.warn("사본 대조 실패: 지자체 {}, 원본 {}", sync.tenantId(), sync.source(), e);
                syncs.markFailed(sync, now().plus(RETRY_AFTER));
            }
        }
        return claimed;
    }

    private void reconcile(CopySync sync) {
        String tenantId = sync.tenantId();
        if (sync.source() == CopySource.BIKE) {
            List<ArrivedLockPendingException> pending = new ArrayList<>();
            reconcile(
                    cursor -> bikePort.listVersions(tenantId, cursor),
                    bikes::findVersions,
                    bikeNos -> bikePort.getSnapshots(tenantId, bikeNos).forEach(bike -> applyBike(bike, pending)));
            if (!pending.isEmpty()) {
                throw new IllegalStateException("반영하지 못한 자전거 " + pending.size() + "대", pending.getFirst());
            }
        } else {
            reconcile(
                    cursor -> stationPort.listVersions(tenantId, cursor),
                    stations::findVersions,
                    stationIds -> stationPort.getSnapshots(tenantId, stationIds).forEach(applyStationChange::execute));
        }
    }

    private void applyBike(BikeSnapshot bike, List<ArrivedLockPendingException> pending) {
        sendEventsBeforeUnlink.execute(bike);
        try {
            applyBikeChange.execute(bike);
        } catch (ArrivedLockPendingException e) {
            pending.add(e);
        }
    }

    private void reconcile(
            Function<@Nullable String, VersionPage> source,
            Function<Collection<String>, Map<String, Long>> copies,
            Consumer<List<String>> fetchAndApply) {
        Set<String> seen = new HashSet<>();
        @Nullable String cursor = null;
        do {
            VersionPage page = source.apply(cursor);
            Map<String, Long> copied = copies.apply(page.versions().keySet());
            List<String> stale = new ArrayList<>();
            page.versions().forEach((id, version) -> {
                if (copied.getOrDefault(id, 0L) < version) {
                    stale.add(id);
                }
            });
            for (int from = 0; from < stale.size(); from += VersionPage.SNAPSHOT_COUNT) {
                fetchAndApply.accept(
                        List.copyOf(stale.subList(from, Math.min(stale.size(), from + VersionPage.SNAPSHOT_COUNT))));
            }
            cursor = page.nextCursor();
            if (cursor != null && !seen.add(cursor)) {
                throw new IllegalStateException("원본이 같은 커서를 다시 보냈습니다");
            }
        } while (cursor != null);
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }
}
