package com.moduta.prediction.domain.relocation;

import java.time.OffsetDateTime;

/**
 * 센터가 마지막으로 받은 계획과 트럭 목표(ERD 3.17). 유효한지는 조회하는 시각으로 판단한다.
 *
 * @param validFrom 재고 기준 적용 구간의 시작(포함)
 * @param validUntil 재고 기준 적용 구간의 끝(제외)
 * @param targetBaseAt 방향과 목표를 저장한 회차
 * @param lastPolicySeq 마지막으로 반영한 트럭 정책 순번
 * @param lastBaseAt 그 순번의 예측 기준 시각
 */
public record CenterPlan(
        String centerId,
        String planId,
        OffsetDateTime validFrom,
        OffsetDateTime validUntil,
        TargetSource targetSource,
        OffsetDateTime targetBaseAt,
        OffsetDateTime targetValidFrom,
        OffsetDateTime targetValidUntil,
        long lastPolicySeq,
        OffsetDateTime lastBaseAt) {

    public boolean isValidAt(OffsetDateTime now) {
        return isWithin(validFrom, validUntil, now);
    }

    public boolean isTargetValidAt(OffsetDateTime now) {
        return isValidAt(now) && isWithin(targetValidFrom, targetValidUntil, now);
    }

    private static boolean isWithin(OffsetDateTime from, OffsetDateTime until, OffsetDateTime time) {
        return !time.isBefore(from) && time.isBefore(until);
    }
}
