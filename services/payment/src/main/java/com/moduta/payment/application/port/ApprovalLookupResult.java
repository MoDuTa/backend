package com.moduta.payment.application.port;

/** 승인 거래 조회의 결과(API 명세서 3.9). */
public enum ApprovalLookupResult {
    APPROVED,
    DECLINED,
    /** 거래가 없다고 분명히 답했다. 응답 없음이나 404와 다르다. */
    NOT_FOUND,
    /** 답이 없거나 알 수 없는 답이다. */
    UNKNOWN
}
