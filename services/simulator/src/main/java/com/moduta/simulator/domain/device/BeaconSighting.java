package com.moduta.simulator.domain.device;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 인식한 비콘의 대표(S2). 인식하지 못한 쪽은 null이다.
 *
 * @param own 반납 판정에 쓰는 자기 지자체의 비콘
 * @param other 안내에만 쓰는 다른 지자체의 비콘
 */
public record BeaconSighting(
        @Nullable SeenBeacon own, @Nullable SeenBeacon other) {

    public static final BeaconSighting NONE = new BeaconSighting(null, null);

    /** 이번에 인식하지 못한 쪽은 멈춘 뒤 마지막으로 인식한 것으로 채운다. */
    public BeaconSighting orRecent(BeaconSighting recent) {
        return new BeaconSighting(own != null ? own : recent.own, other != null ? other : recent.other);
    }

    /** 부팅한 뒤에 인식한 것만 남긴다. 그전에 인식한 것은 지금 부팅의 경과 시간으로 적을 수 없다. */
    public BeaconSighting seenSince(OffsetDateTime bootedAt) {
        return new BeaconSighting(seenSince(own, bootedAt), seenSince(other, bootedAt));
    }

    private static @Nullable SeenBeacon seenSince(@Nullable SeenBeacon beacon, OffsetDateTime bootedAt) {
        return beacon == null || beacon.seenAt().isBefore(bootedAt) ? null : beacon;
    }
}
