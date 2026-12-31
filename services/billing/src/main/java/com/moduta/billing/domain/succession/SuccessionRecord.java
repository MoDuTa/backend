package com.moduta.billing.domain.succession;

/**
 * 이미 남긴 승계 요청과 그 결과.
 *
 * @param requestId 기록을 가진 반영 요청 번호. 원본이 같아 연결된 번호로 찾았으면 처음 건의 번호다
 */
public record SuccessionRecord(String requestId, String userId, String contentHash, SuccessionDecision decision) {

    /** 탈퇴 처리 중이라 저장하지 않은 건만 다시 판정한다(D-BIL-35). */
    public boolean isWithdrawing() {
        return decision.outcome() == SuccessionOutcome.WITHDRAWING;
    }
}
