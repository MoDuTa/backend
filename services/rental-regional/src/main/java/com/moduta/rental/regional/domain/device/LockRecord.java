package com.moduta.rental.regional.domain.device;

import com.moduta.rental.regional.domain.device.StatusReport.BeaconId;
import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 잠금 결과의 내용(API 명세서 1.3 {@code LOCK_RESULT}).
 *
 * @param isSessionDiscarded 단말이 반납될 것으로 보고 세션을 버렸는지
 * @param beacon 자기 지자체 비콘 가운데 가장 센 것
 * @param otherBeacon 다른 지자체 비콘 가운데 가장 센 것. 안내에만 쓴다
 * @param fixes 멈춘 뒤 잰 최근 GPS 위치
 */
public record LockRecord(
        boolean isLeverLocked,
        boolean isSessionDiscarded,
        @Nullable BeaconId beacon,
        @Nullable BeaconId otherBeacon,
        List<Fix> fixes) {

    /** 단말이 잰 위치 하나 */
    public record Fix(Position position, BigDecimal horizontalErrorM) {}
}
