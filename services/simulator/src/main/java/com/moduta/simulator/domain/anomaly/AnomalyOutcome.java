package com.moduta.simulator.domain.anomaly;

/** 대상 하나에 이상 재현을 켜거나 끈 결과(API-SIM-06). */
public enum AnomalyOutcome {
    TURNED_ON,
    /** 이미 켜져 있어 처음 켠 시각을 그대로 둠(E2) */
    ALREADY_ON,
    TURNED_OFF,
    NOT_ON,
    /** 한 번 일어나는 재현을 함 */
    DONE,
    /** 이미 열려 있어 무단 열림을 하지 않음(E3) */
    ALREADY_OPEN;

    /** 대상을 바꿨는지. 바꾼 것만 조작 기록을 남긴다. */
    public boolean isChanged() {
        return this == TURNED_ON || this == TURNED_OFF || this == DONE;
    }
}
