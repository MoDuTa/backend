package com.moduta.simulator.domain.anomaly;

import java.time.OffsetDateTime;

/** 두 pod가 함께 켜거나 꺼도 한 번만 바뀌는 쓰기. 바뀐 행 수를 돌려준다. */
public interface AnomalySettingRepositoryCustom {

    /** 이미 켜져 있으면 0. 처음 켠 시각은 바뀌지 않는다. */
    int turnOnIfAbsent(AnomalySettingId id, String operatorId, OffsetDateTime now);

    /** 켜져 있지 않으면 0 */
    int turnOff(AnomalySettingId id);
}
