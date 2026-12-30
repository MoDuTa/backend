package com.moduta.rental.regional.domain.lock;

import com.moduta.rental.regional.domain.copy.BeaconStation;
import com.moduta.rental.regional.domain.device.LockRecord;
import org.jspecify.annotations.Nullable;

/**
 * 잠금 한 건의 반납 판정(R-RNT-09).
 *
 * @param denyReason 반납할 수 없는 까닭. 반납할 수 있으면 null
 * @param beaconId 고른 자기 지자체 비콘
 * @param stationId 그 비콘이 설치된 대여소
 * @param distanceM 가운데 위치와 그 대여소 사이의 거리
 */
public record ReturnVerdict(
        @Nullable DenyReason denyReason,
        @Nullable String beaconId,
        @Nullable String stationId,
        LockPosition position,
        @Nullable Integer distanceM) {

    /** 대여소에서 이만큼 떨어지면 반납으로 보지 않는다(기능명세서 0.5) */
    private static final int MAX_DISTANCE_M = 100;

    /**
     * 비콘, 설치된 대여소, 운영 상태, GPS 순으로 확인해 처음 걸린 것을 사유로 한다.
     *
     * @param ownBeaconId 자기 지자체 비콘. 인식하지 못했으면 null
     * @param station 그 비콘이 설치된 대여소의 사본. 사본에 없으면 null
     */
    public static ReturnVerdict of(LockRecord lock, @Nullable String ownBeaconId, @Nullable BeaconStation station) {
        LockPosition position = LockPosition.of(lock.fixes());
        if (ownBeaconId == null) {
            // 자기 지자체 자리에 다른 지자체의 비콘이 실려 와도 다른 지자체로 본다
            boolean hasOther = lock.otherBeacon() != null || lock.beacon() != null;
            DenyReason reason = hasOther ? DenyReason.OTHER_TENANT : DenyReason.NO_BEACON;
            return new ReturnVerdict(reason, null, null, position, null);
        }
        if (station == null) {
            return new ReturnVerdict(DenyReason.BEACON_UNKNOWN, ownBeaconId, null, position, null);
        }
        @Nullable Integer distanceM = position.distanceTo(station.position());
        @Nullable DenyReason reason = null;
        if (!station.isOperating()) {
            reason = DenyReason.STATION_CLOSED;
        } else if (distanceM != null && distanceM > MAX_DISTANCE_M) {
            reason = DenyReason.GPS_TOO_FAR;
        }
        return new ReturnVerdict(reason, ownBeaconId, station.stationId(), position, distanceM);
    }

    public boolean isReturnable() {
        return denyReason == null;
    }

    /** 위치가 모자라 GPS를 보지 않고 판정했는지(E6) */
    public boolean isGpsShort() {
        return position.center() == null;
    }
}
