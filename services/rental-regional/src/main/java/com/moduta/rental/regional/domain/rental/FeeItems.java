package com.moduta.rental.regional.domain.rental;

import com.moduta.rental.regional.domain.copy.PolicyVersion;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * 대여에 고정하는 요금 항목(ERD 3.4)과 초과 요금 계산(R-RNT-10).
 *
 * @param chargeUnitMinutes 과금 단위(분)
 * @param unitFee 단위 요금(원)
 * @param graceMinutes 유예시간(분)
 * @param feeCap 요금 상한(원). null이면 상한이 없다
 * @param theftHours 도난 기준(시간)
 */
public record FeeItems(
        String policyVersion,
        int chargeUnitMinutes,
        int unitFee,
        int graceMinutes,
        @Nullable Integer feeCap,
        int theftHours) {

    /** 요금 항목은 한꺼번에 고정한다. 상한을 뺀 값이 하나라도 없는 버전이면 비어 있다. */
    public static Optional<FeeItems> of(PolicyVersion policy) {
        Integer chargeUnitMinutes = policy.chargeUnitMinutes();
        Integer unitFee = policy.unitFee();
        Integer graceMinutes = policy.graceMinutes();
        Integer theftHours = policy.theftHours();
        if (chargeUnitMinutes == null || unitFee == null || graceMinutes == null || theftHours == null) {
            return Optional.empty();
        }
        return Optional.of(new FeeItems(
                policy.policyVersion(), chargeUnitMinutes, unitFee, graceMinutes, policy.feeCap(), theftHours));
    }

    /** 도난 전환 예정 시각 */
    public OffsetDateTime theftConvertAt(OffsetDateTime dueAt) {
        return dueAt.plusHours(theftHours);
    }

    /** 초과 요금(원). 종료 시각이 도난 전환 예정 시각보다 늦으면 그 시각까지만 센다(D-RNT-182). */
    public int calculate(OffsetDateTime dueAt, OffsetDateTime endedAt) {
        Duration limit = Duration.ofHours(theftHours);
        Duration elapsed = Duration.between(dueAt, endedAt);
        Duration overdue = elapsed.compareTo(limit) > 0 ? limit : elapsed;
        if (overdue.compareTo(Duration.ofMinutes(graceMinutes)) <= 0) {
            return 0;
        }
        Duration unit = Duration.ofMinutes(chargeUnitMinutes);
        long units = overdue.dividedBy(unit);
        if (unit.multipliedBy(units).compareTo(overdue) < 0) {
            units++;
        }
        long fee = Math.multiplyExact(units, (long) unitFee);
        return Math.toIntExact(feeCap == null ? fee : Math.min(fee, feeCap));
    }

    /** 늦은 반납인지. 요금과 달리 실제 종료 시각으로 정한다(D-RNT-133). */
    public boolean isLateReturn(OffsetDateTime dueAt, OffsetDateTime endedAt) {
        return endedAt.isAfter(dueAt.plusMinutes(graceMinutes));
    }
}
