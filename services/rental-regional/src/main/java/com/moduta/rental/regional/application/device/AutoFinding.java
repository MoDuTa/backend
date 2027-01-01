package com.moduta.rental.regional.application.device;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.FoundBikes;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.bike.BikeSeen;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageCause;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.copy.BeaconStation;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 잠긴 채 비콘을 인식한 미회수 자전거를 되돌린다(F-RNT-16 5단계, F-RNT-09 A1·A2). 자전거의 단말 메시지를 처리하는 트랜잭션에서 부른다.
 *
 * <p>미배치 자전거는 거치 스캔으로만 대기가 되므로 보지 않는다(E3).
 */
@Component
@RequiredArgsConstructor
class AutoFinding {

    private final BikeLocks bikes;
    private final BikeUsageRepository usages;
    private final FoundBikes foundBikes;
    private final StationCopyRepository stations;
    private final AnomalyRepository anomalies;
    private final DatabaseTime databaseTime;

    /**
     * 자전거를 잠그고 판정한다. 자기 지자체 비콘을 미회수가 되기 전에 인식했으면 다른 지자체 비콘을 본다(E2·E4).
     *
     * @param seen 이번 상태 보고로 알게 된 값
     * @param otherSeenAt 다른 지자체 비콘을 인식한 시각. 알 수 없으면 null
     */
    void judge(BikeSeen seen, @Nullable OffsetDateTime otherSeenAt) {
        // 거의 모든 보고는 여기서 끝난다. 대여가 쓰는 행을 잠그지 않는다
        if (!seen.isLocked() || !isUnrecovered(usages.get(seen.bikeNo()))) {
            return;
        }
        LockedBike bike = bikes.lock(seen.bikeNo()).orElseThrow();
        BikeUsage usage = bike.usage();
        if (!isUnrecovered(usage)) {
            return;
        }
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        Optional<String> stationId = Optional.ofNullable(seen.beaconId())
                .flatMap(stations::findByBeacon)
                .map(BeaconStation::stationId);
        if (stationId.filter(usage::isAutoLostAt).isPresent()) {
            foundBikes.restore(bike, stationId.get(), UsageCause.SIGNAL_RESTORED, null, null, now);
        } else if (isSeenAfterLost(usage, seen.beaconSeenAt())) {
            stationId.ifPresent(id -> restoreAsFound(bike, seen, id, now));
        } else if (isSeenAfterLost(usage, otherSeenAt)) {
            leaveFoundInOtherTenant(usage, seen, otherSeenAt, now);
        }
    }

    private static boolean isUnrecovered(BikeUsage usage) {
        return usage.status() == UsageStatus.UNRECOVERED;
    }

    /** 미회수가 되기 전에 인식한 비콘은 옮겨지기 전의 위치일 수 있다(D-RNT-63, E4). */
    private static boolean isSeenAfterLost(BikeUsage usage, @Nullable OffsetDateTime seenAt) {
        return seenAt != null && seenAt.isAfter(usage.stateChangedAt());
    }

    private void restoreAsFound(LockedBike bike, BikeSeen seen, String stationId, OffsetDateTime now) {
        BikeUsage usage = bike.usage();
        foundBikes.restore(bike, stationId, UsageCause.AUTO_FOUND, null, null, now);
        anomalies.insertIfAbsent(new Anomaly(
                AnomalyType.AUTO_FOUND,
                usage.bikeNo(),
                stationId,
                null,
                null,
                Map.of(
                        "unrecoveredReason", Objects.requireNonNull(usage.unrecoveredReason()),
                        "beaconId", Objects.requireNonNull(seen.beaconId()),
                        "beaconSeenAt", Objects.requireNonNull(seen.beaconSeenAt())),
                now));
    }

    /** 관리자가 회수를 배정하도록 남긴다(E2). 보고가 되풀이되므로 미회수 한 번에 지자체마다 한 건이다(D-RNT-239). */
    private void leaveFoundInOtherTenant(
            BikeUsage usage, BikeSeen seen, @Nullable OffsetDateTime otherSeenAt, OffsetDateTime now) {
        String tenantId = Objects.requireNonNull(seen.otherTenantId());
        anomalies.insertIfAbsent(Anomaly.foundInOtherTenant(
                usage.bikeNo(),
                usage.stateChangedAt(),
                tenantId,
                Map.of(
                        "tenantId", tenantId,
                        "beaconId", Objects.requireNonNull(seen.otherBeaconId()),
                        "beaconSeenAt", Objects.requireNonNull(otherSeenAt)),
                now));
    }
}
