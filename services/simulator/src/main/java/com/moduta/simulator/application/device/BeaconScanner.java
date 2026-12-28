package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.copy.BeaconStatus;
import com.moduta.simulator.domain.copy.VirtualBeaconRepository;
import com.moduta.simulator.domain.device.BeaconSighting;
import com.moduta.simulator.domain.device.SeenBeacon;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.device.VirtualLocation;
import com.moduta.simulator.domain.device.VirtualLocationRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** S2 비콘 인식. 단말 행을 잠근 트랜잭션 안에서 부른다. */
@Component
@RequiredArgsConstructor
class BeaconScanner {

    private final VirtualBeaconRepository beacons;
    private final VirtualLocationRepository locations;

    /**
     * 지금 인식한 비콘을 남기고 돌려준다. 대여소가 아니면 없다.
     *
     * <p>모든 비콘의 세기와 인식 시각이 같으므로 식별번호가 가장 작은 것이 대표다.
     */
    BeaconSighting scan(VirtualDevice device, VirtualLocation location, OffsetDateTime now) {
        String stationId = location.getStationId();
        if (stationId == null) {
            return BeaconSighting.NONE;
        }
        List<BeaconStatus> audible = beacons.findAudible(stationId);
        String ownTenantId = device.getTenantId();
        BeaconSighting seen = new BeaconSighting(
                first(audible, beacon -> beacon.tenantId().equals(ownTenantId), now),
                first(audible, beacon -> !beacon.tenantId().equals(ownTenantId), now));
        locations.saveSeen(device.getDeviceId(), seen);
        return seen;
    }

    private static @Nullable SeenBeacon first(
            List<BeaconStatus> audible, Predicate<BeaconStatus> side, OffsetDateTime now) {
        return audible.stream()
                .filter(side)
                .findFirst()
                .map(beacon -> new SeenBeacon(beacon.tenantId(), beacon.beaconId(), now))
                .orElse(null);
    }
}
