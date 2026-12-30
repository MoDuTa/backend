package com.moduta.rental.regional.domain.rental;

import java.time.Duration;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 단말 기록의 보존 기간(ERD 6장, 부록 B.3). 지났으면 기록이 없어도 일어나지 않았다고 볼 수 없다. */
public final class EventRetention {

    private static final Duration RETENTION = Duration.ofDays(90);

    /** 도난 전환 뒤 반납 확인 실패를 신고할 수 있는 기간. 이 동안은 단말 기록을 지우지 않는다 */
    private static final Duration REPORT_PERIOD_AFTER_THEFT = Duration.ofDays(7);

    private EventRetention() {}

    /**
     * 그 대여의 해제 기록이 지워지지 않았는지. 도난 전환된 대여가 반납으로 정정되면 전환 시각이 남아도 신고 기간은 없다.
     *
     * @param endReason 끝나지 않은 대여면 null
     * @param hasReceivedReport 처리 전 신고가 있는지
     */
    public static boolean isKept(
            OffsetDateTime startedAt,
            @Nullable EndReason endReason,
            @Nullable OffsetDateTime theftConvertedAt,
            boolean hasReceivedReport,
            OffsetDateTime now) {
        return endReason == null
                || hasReceivedReport
                || startedAt.isAfter(now.minus(RETENTION))
                || (endReason == EndReason.THEFT_CONVERTED
                        && theftConvertedAt != null
                        && theftConvertedAt.isAfter(now.minus(REPORT_PERIOD_AFTER_THEFT)));
    }
}
