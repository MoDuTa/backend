package com.moduta.prediction.infra;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** 바깥에 보내는 시각. DB에서 읽은 시각도 {@code +09:00}으로 적는다(공통 규격). */
public final class KoreanTime {

    private static final ZoneOffset KOREA = ZoneOffset.ofHours(9);

    private KoreanTime() {}

    public static OffsetDateTime of(OffsetDateTime time) {
        return time.withOffsetSameInstant(KOREA);
    }
}
