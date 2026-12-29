package com.moduta.prediction.domain.copy;

/** 사본 대조에서 지자체 상태를 맞춘 결과(ERD 3.3 {@code tenant_result}). */
public enum TenantSyncResult {
    /** 사본과 같음 */
    SAME,
    /** 사본을 고침 */
    FIXED,
    /** tenant가 응답하지 않았거나 계약과 다르게 답해 지금 사본을 그대로 씀 */
    NO_RESPONSE
}
