package com.moduta.rental.regional.domain.bike;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 다시 보낼 때가 된 장기 미회수 표시.
 *
 * @param resendAt 저장돼 있던 다시 보낼 시각
 * @param failureProcessedAt 마지막 회수 실패 신고를 반영한 시각. 처리 결과가 정리됐으면 없다
 */
public record LongResend(
        LongUnrecovered change,
        OffsetDateTime resendAt,
        @Nullable OffsetDateTime failureProcessedAt) {

    /** 회수 실패 신고를 반영하고 처음 다시 보낼 때까지의 시간(기능명세서 0.6) */
    public static final Duration FIRST = Duration.ofMinutes(10);

    private static final List<Duration> LATER =
            List.of(Duration.ofHours(1), Duration.ofDays(1), Duration.ofDays(2), Duration.ofDays(3));

    /** 이번 다음에 보낼 시각. 지난 회차는 건너뛰고, 3일(안)이 지나면 없다. */
    public @Nullable OffsetDateTime nextAfter(OffsetDateTime now) {
        if (failureProcessedAt == null) {
            return null;
        }
        return LATER.stream()
                .map(failureProcessedAt::plus)
                .filter(next -> next.isAfter(now))
                .findFirst()
                .orElse(null);
    }
}
