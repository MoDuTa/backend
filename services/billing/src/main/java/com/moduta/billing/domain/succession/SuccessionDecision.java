package com.moduta.billing.domain.succession;

import org.jspecify.annotations.Nullable;

/**
 * 승계 요청의 판정 결과. 결과마다 있는 값이 다르다(ERD 3.7 {@code ck_succ_outcome}).
 *
 * @param successionId 저장 번호. 저장한 건만
 * @param initialState 최초 발급 상태. 저장한 건만. 나중에 발급되거나 소멸해도 바뀌지 않는다
 * @param withdrawalRequestId 접수돼 있던 탈퇴 요청 번호. 탈퇴 처리 중인 건만
 */
public record SuccessionDecision(
        SuccessionOutcome outcome,
        @Nullable String successionId,
        @Nullable SuccessionState initialState,
        @Nullable String withdrawalRequestId,
        @Nullable SuccessionRejectReason rejectReason,
        @Nullable SuccessionHoldReason holdReason) {

    public static SuccessionDecision stored(String successionId, SuccessionState initialState) {
        return new SuccessionDecision(SuccessionOutcome.STORED, successionId, initialState, null, null, null);
    }

    public static SuccessionDecision withdrawing(String withdrawalRequestId) {
        return new SuccessionDecision(SuccessionOutcome.WITHDRAWING, null, null, withdrawalRequestId, null, null);
    }

    public static SuccessionDecision rejected(SuccessionRejectReason reason) {
        return new SuccessionDecision(SuccessionOutcome.REJECTED, null, null, null, reason, null);
    }

    public static SuccessionDecision held(SuccessionHoldReason reason) {
        return new SuccessionDecision(SuccessionOutcome.HELD, null, null, null, null, reason);
    }
}
