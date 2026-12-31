package com.moduta.simulator.domain.anomaly;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 콘솔에서 고를 수 있는 이상 재현과 그 대상(R-SIM-06). */
@Getter
@RequiredArgsConstructor
public enum RequestedAnomaly {
    LTE_DOWN(AnomalyTargetType.DEVICE, AnomalyType.LTE_DOWN),
    BLE_NO_RESPONSE(AnomalyTargetType.DEVICE, AnomalyType.BLE_NO_RESPONSE),
    UNLOCK_BLOCKED(AnomalyTargetType.DEVICE, AnomalyType.UNLOCK_BLOCKED),
    UNLOCK_SENSOR_ERROR(AnomalyTargetType.DEVICE, AnomalyType.UNLOCK_SENSOR_ERROR),
    LEVER_HALF_LOCKED(AnomalyTargetType.DEVICE, AnomalyType.LEVER_HALF_LOCKED),
    SIGNATURE_MISMATCH(AnomalyTargetType.DEVICE, AnomalyType.SIGNATURE_MISMATCH),
    FAKE_CANDIDATE(AnomalyTargetType.DEVICE, AnomalyType.FAKE_CANDIDATE),
    GPS_NONE(AnomalyTargetType.DEVICE, AnomalyType.GPS_NONE),
    GPS_OFFSET(AnomalyTargetType.DEVICE, AnomalyType.GPS_OFFSET),
    FORCE_OPEN(AnomalyTargetType.DEVICE, null),
    REBOOT(AnomalyTargetType.DEVICE, null),
    BEACON_OFF(AnomalyTargetType.BEACON, AnomalyType.BEACON_OFF),
    CANCEL_DECLINE(AnomalyTargetType.PG, AnomalyType.CANCEL_DECLINE),
    CANCEL_NO_RESPONSE(AnomalyTargetType.PG, AnomalyType.CANCEL_NO_RESPONSE),
    ALL_NO_RESPONSE(AnomalyTargetType.PG, AnomalyType.ALL_NO_RESPONSE);

    private final AnomalyTargetType targetType;

    /** 저장할 설정. 한 번 일어나고 끝나는 재현이면 null */
    private final @Nullable AnomalyType setting;

    /** 그 대상에 켜거나 끌 수 있는지. 한 번 일어나는 재현은 끌 것이 없다. */
    public boolean isApplicableTo(AnomalyTargetType type, boolean isEnabled) {
        return targetType == type && (isEnabled || setting != null);
    }
}
