package com.moduta.simulator.application.device;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.application.device.LeverLocker.LeverLock;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.copy.StationCopyRepository;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import com.moduta.simulator.domain.device.VirtualLocation;
import com.moduta.simulator.domain.device.VirtualLocationRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 가상 단말을 잠그고, 도착 시각이 지났으면 도착과 예약한 잠금을 먼저 반영한다(D-SIM-22, D-SIM-41). 부르는 쪽의 트랜잭션 안에서 부른다.
 *
 * <p>도착만 확정하고 예약한 잠금을 빠뜨리지 않도록 도착은 여기서만 확정한다.
 */
@Component
@RequiredArgsConstructor
class DeviceLocker {

    /**
     * 도착까지 반영한 단말.
     *
     * @param now 단말을 잠근 뒤에 읽은 DB 시각
     * @param reservedLock 지금 도착해서 한 잠금. 하지 않았으면 null
     */
    record SettledDevice(
            LockedCandidate locked,
            VirtualLocation location,
            OffsetDateTime now,
            @Nullable LeverLock reservedLock) {}

    private final VirtualDeviceRepository devices;
    private final VirtualLocationRepository locations;
    private final StationCopyRepository stations;
    private final AnomalySettingRepository anomalySettings;
    private final LeverLocker levers;
    private final DatabaseTime databaseTime;

    /** 식별번호가 연결되지 않은 단말이면 null이다. */
    @Nullable
    SettledDevice lock(String deviceId) {
        VirtualDevice device = lockRow(deviceId);
        return device == null
                ? null
                : settle(new LockedCandidate(device, false, anomalySettings.findDeviceAnomalies(deviceId)));
    }

    /**
     * 단말 행만 잠근다. 도착을 확정하면 그 대여소의 외래 키도 잡으므로, 대여소로 가는 단말이면 대여소를 먼저 잡는다. 놓기와 순서가 같아야 서로 기다리지 않는다(ERD 3.2).
     */
    @Nullable
    VirtualDevice lockRow(String deviceId) {
        String arrivingId = locations.findMovingTo(deviceId);
        if (arrivingId != null) {
            stations.lockForPlacement(List.of(arrivingId));
        }
        return devices.lockLinked(deviceId);
    }

    /** {@link #lockRow}로 잠근 단말에 도착을 반영한다. */
    SettledDevice settle(LockedCandidate locked) {
        String deviceId = locked.device().getDeviceId();
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        VirtualLocation moving = locations.get(deviceId);
        if (!moving.hasArrivedAt(now)
                || locations.arrive(deviceId, Objects.requireNonNull(moving.getMoveArriveAt())) == 0) {
            return new SettledDevice(locked, moving, now, null);
        }
        VirtualLocation arrived = locations.get(deviceId);
        if (!moving.isLockOnArrival()) {
            return new SettledDevice(locked, arrived, now, null);
        }
        LeverLock lock = levers.lock(locked, arrived, now);
        // 잠금 상태와 사건 순번이 바뀌었다
        VirtualDevice changed = Objects.requireNonNull(devices.findLinked(deviceId));
        return new SettledDevice(
                new LockedCandidate(changed, locked.isFake(), locked.anomalies()), locations.get(deviceId), now, lock);
    }
}
