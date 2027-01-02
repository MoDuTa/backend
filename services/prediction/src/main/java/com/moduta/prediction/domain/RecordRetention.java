package com.moduta.prediction.domain;

import java.time.OffsetDateTime;

/** 기록의 보존 기간(기능명세서 0.5). 지우는 일은 하루 한 번이고 쓰고 있는 회차는 남으므로 조회에서도 이 기간으로 자른다. */
public final class RecordRetention {

    /** 90일(안). 예측값과 예측 오차의 90일은 AI팀과 합의한 값이다(D-PRD-10). */
    public static final int DAYS = 90;

    private RecordRetention() {}

    /** 이 시각부터의 기록이 보존 기간 안이다. */
    public static OffsetDateTime oldest(OffsetDateTime now) {
        return now.minusDays(DAYS);
    }
}
