package com.moduta.rental.regional.domain.rental;

import java.time.Duration;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 대여를 시작할 때 고정한 요금 항목과 초과 요금 계산(R-RNT-10).
 *
 * @param feeCap 요금 상한(원). null이면 상한이 없다
 * @param theftHours 지자체 도난 기준(시간)
 */
public record FeeTerms(
        String policyVersion,
        int chargeUnitMinutes,
        int unitFee,
        int graceMinutes,
        @Nullable Integer feeCap,
        int theftHours) {

    /** 도난 전환 예정 시각. 초과 시간도 이때까지만 센다(D-RNT-182). */
    public OffsetDateTime theftConvertAt(OffsetDateTime dueAt) {
        return dueAt.plusHours(theftHours);
    }

    /** 유예시간이 지나 끝났는지. 초과 요금이 0원이어도 같다(D-RNT-133). */
    public boolean isLate(OffsetDateTime dueAt, OffsetDateTime endedAt) {
        return endedAt.isAfter(dueAt.plusMinutes(graceMinutes));
    }

    /** {@code endedAt}에 끝났을 때의 초과 요금. 유예시간을 넘기면 반납 예정 시각부터 센다. */
    public int overFee(OffsetDateTime dueAt, OffsetDateTime endedAt) {
        OffsetDateTime limit = theftConvertAt(dueAt);
        Duration over = Duration.between(dueAt, endedAt.isAfter(limit) ? limit : endedAt);
        if (over.compareTo(Duration.ofMinutes(graceMinutes)) <= 0) {
            return 0;
        }
        Duration unit = Duration.ofMinutes(chargeUnitMinutes);
        long units = over.dividedBy(unit);
        if (unit.multipliedBy(units).compareTo(over) < 0) {
            units++;
        }
        long fee = units * unitFee;
        return Math.toIntExact(feeCap == null ? fee : Math.min(fee, feeCap));
    }
}
