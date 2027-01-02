package com.moduta.rental.regional.domain.device;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 단말의 상태 보고(API-RNT-12).
 *
 * @param sentAt 보고 시점
 * @param position 가장 최근에 잰 GPS 위치. 재지 못했으면 null
 * @param beacon 최근 인식한 자기 지자체 대표 비콘. 움직이면 단말이 지워 null이다
 * @param otherBeacon 최근 인식한 다른 지자체 비콘 가운데 가장 센 것. 반납 판정에 쓰지 않는다
 * @param unlockRecords 최근 요청별 해제 실행 기록
 * @param eventSeqs 함께 실은 사건 순번
 */
public record StatusReport(
        DeviceTime sentAt,
        boolean isOpen,
        int batteryPercent,
        @Nullable Position position,
        @Nullable SeenBeacon beacon,
        @Nullable SeenBeacon otherBeacon,
        List<UnlockRecord> unlockRecords,
        List<Long> eventSeqs) {

    public record BeaconId(String tenantId, String beaconId) {}

    /**
     * 단말이 기억한 비콘.
     *
     * @param seenAt 인식한 때. 보고 전의 부팅일 수 있다
     */
    public record SeenBeacon(BeaconId id, DeviceTime seenAt) {}
}
