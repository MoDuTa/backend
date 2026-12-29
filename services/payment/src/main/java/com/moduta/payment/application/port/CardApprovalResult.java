package com.moduta.payment.application.port;

/** 카드 승인 요청의 결과(API 명세서 3.9). */
public enum CardApprovalResult {
    APPROVED,
    DECLINED,
    /** 답이 없거나 알 수 없는 답이다. 승인됐을 수 있으므로 실패로 보지 않는다(R-PAY-03). */
    UNKNOWN
}
