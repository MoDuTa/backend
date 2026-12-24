package com.moduta.simulator.domain.anomaly;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 켜져 있는 이상 재현(R-SIM-06). 끄면 행을 지운다. */
@Getter
@Entity
@IdClass(AnomalySettingId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnomalySetting {

    /** 결제 시뮬레이터는 하나라 대상 번호가 정해져 있다. */
    public static final String PG_TARGET_ID = "PG";

    @Id
    @Enumerated(EnumType.STRING)
    private AnomalyTargetType targetType;

    @Id
    private String targetId;

    @Id
    @Enumerated(EnumType.STRING)
    private AnomalyType anomalyType;

    private OffsetDateTime turnedOnAt;
}
