package com.moduta.rental.regional.domain.device;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import org.jspecify.annotations.Nullable;

/** 단말의 시각을 서버 시각으로 계산한 범위(R-RNT-06). 앞쪽과 뒤쪽 사이의 어느 때인지는 모른다. */
public record TimeRange(OffsetDateTime from, OffsetDateTime to) {

    /** 전송 지연 상한(기능명세서 0.5, D-RNT-185) */
    private static final Duration MAX_SEND_DELAY = Duration.ofSeconds(10);

    /** 부팅 뒤 {@code elapsedMs}에 보낸 LTE 메시지를 {@code receivedAt}에 받았을 때, 그 부팅이 시작된 시각 */
    public static TimeRange bootedAt(OffsetDateTime receivedAt, long elapsedMs) {
        OffsetDateTime latest = receivedAt.minus(elapsedMs, ChronoUnit.MILLIS);
        return new TimeRange(latest.minus(MAX_SEND_DELAY), latest);
    }

    /**
     * 저장한 기준점에서 그 부팅이 시작된 범위를 정한다(ERD 3.17).
     *
     * @param from 메시지로 정한 이른 쪽. 승인 응답만 받았으면 {@code to}와 같아 이른 쪽을 알려 주지 않는다
     * @param approvedFrom 승인 응답으로 정한 이른 쪽. 승인 응답을 받지 않았으면 null
     */
    static TimeRange ofBoot(OffsetDateTime from, OffsetDateTime to, @Nullable OffsetDateTime approvedFrom) {
        if (approvedFrom == null) {
            return new TimeRange(from, to);
        }
        boolean isApprovedLater = from.isEqual(to) || approvedFrom.isAfter(from);
        OffsetDateTime earliest = isApprovedLater ? approvedFrom : from;
        return new TimeRange(earliest.isAfter(to) ? to : earliest, to);
    }

    public TimeRange plusMillis(long millis) {
        return new TimeRange(from.plus(millis, ChronoUnit.MILLIS), to.plus(millis, ChronoUnit.MILLIS));
    }
}
