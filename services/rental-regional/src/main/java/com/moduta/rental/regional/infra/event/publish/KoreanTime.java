package com.moduta.rental.regional.infra.event.publish;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** 이벤트에 담는 시각. DB에서 읽은 시각도 한국 시간대로 적는다. */
final class KoreanTime {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private KoreanTime() {}

    static OffsetDateTime of(Instant time) {
        return time.atZone(KOREA).toOffsetDateTime();
    }
}
