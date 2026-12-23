package com.moduta.simulator.domain.anomaly;

/** 이상 재현의 종류(R-SIM-06). 한 번 일어나고 끝나는 무단 열림과 재부팅은 저장하지 않아 여기에 없다. */
public enum AnomalyType {
    LTE_DOWN,
    BLE_NO_RESPONSE,
    UNLOCK_BLOCKED,
    UNLOCK_SENSOR_ERROR,
    LEVER_HALF_LOCKED,
    SIGNATURE_MISMATCH,
    FAKE_CANDIDATE,
    GPS_NONE,
    GPS_OFFSET,
    BEACON_OFF,
    CANCEL_DECLINE,
    CANCEL_NO_RESPONSE,
    ALL_NO_RESPONSE
}
