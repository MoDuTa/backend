package com.moduta.rental.regional.domain.device;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;

/** 단말의 시각을 서버 시각으로 계산한 범위(R-RNT-06). 앞쪽과 뒤쪽 사이의 어느 때인지는 모른다. */
public record TimeRange(OffsetDateTime from, OffsetDateTime to) {

    /** 전송 지연 상한(기능명세서 0.5, D-RNT-185) */
    private static final Duration MAX_SEND_DELAY = Duration.ofSeconds(10);

    /** 부팅 뒤 {@code elapsedMs}에 보낸 LTE 메시지를 {@code receivedAt}에 받았을 때, 그 부팅이 시작된 시각 */
    public static TimeRange bootedAt(OffsetDateTime receivedAt, long elapsedMs) {
        OffsetDateTime latest = receivedAt.minus(elapsedMs, ChronoUnit.MILLIS);
        return new TimeRange(latest.minus(MAX_SEND_DELAY), latest);
    }

    public TimeRange plusMillis(long millis) {
        return new TimeRange(from.plus(millis, ChronoUnit.MILLIS), to.plus(millis, ChronoUnit.MILLIS));
    }
}
