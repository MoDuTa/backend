package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 끝난 호출에 남기는 값(ERD 3.23).
 *
 * @param reason 불러서 성공했으면 null
 * @param attemptCount 예측 API를 부른 횟수. 부르지 않았으면 0
 * @param responseMs 마지막 호출의 응답 시간. 답을 받지 못했으면 null
 * @param isPartial prediction이 일부를 버리고 나머지만 저장했는지
 * @param policyValidFrom 마일리지 정책 유효 구간의 시작. 다른 API면 null
 * @param policyValidUntil 마일리지 정책 유효 구간의 끝. 다른 API면 null
 */
public record CallOutcome(
        @Nullable CallReason reason,
        int attemptCount,
        @Nullable Integer responseMs,
        boolean isPartial,
        @Nullable OffsetDateTime policyValidFrom,
        @Nullable OffsetDateTime policyValidUntil,
        CallCounts counts) {

    /** 부르지 않았거나 결과를 받지 못한 호출 */
    public static CallOutcome of(CallReason reason, int attemptCount, @Nullable Integer responseMs) {
        return new CallOutcome(reason, attemptCount, responseMs, false, null, null, CallCounts.NONE);
    }

    /** 응답을 저장한 호출 */
    public static CallOutcome saved(
            int attemptCount, @Nullable Integer responseMs, boolean isPartial, CallCounts counts) {
        return new CallOutcome(null, attemptCount, responseMs, isPartial, null, null, counts);
    }

    /** 응답은 받았지만 적용할 결과가 하나도 없는 호출. 전체 계획이면 재고 기준은 저장했을 수 있다(D-PRD-42). */
    public static CallOutcome noResult(
            int attemptCount, @Nullable Integer responseMs, boolean isPartial, CallCounts counts) {
        return new CallOutcome(CallReason.NO_RESULT, attemptCount, responseMs, isPartial, null, null, counts);
    }

    public CallOutcome withPolicyValidity(OffsetDateTime from, OffsetDateTime until) {
        return new CallOutcome(reason, attemptCount, responseMs, isPartial, from, until, counts);
    }

    public boolean isSuccess() {
        return reason == null || reason == CallReason.NO_TARGET_STATION;
    }
}
