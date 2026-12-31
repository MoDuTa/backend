package com.moduta.billing.domain.opscase;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 사람이 확인할 일의 종류(ERD 3.16). 구현한 기능이 쓰는 값부터 둔다. */
@Getter
@RequiredArgsConstructor
public enum OpsCaseType {
    /** 이미 끝난 결제 시도에 성공이 옴 */
    LATE_SUCCESS(Handling.ASSIGN),
    /** 결제나 환불 결과의 대상이나 금액이 저장한 것과 다름 */
    RESULT_MISMATCH(Handling.ASSIGN),
    /** 차액 환불의 실패가 확정됨 */
    DIFF_REFUND_FAILED(Handling.ASSIGN),
    /** 요금 정정을 최종 거절함 */
    CORRECTION_REJECTED(Handling.ROOT),
    /** 같은 확정 차수인데 금액이나 종료 사유가 다름 */
    CHARGE_CONFLICT(Handling.ROOT),
    /** 환불된 이용권에 늦은 대여 확정이 옴 */
    REFUNDED_PASS_RIDE(Handling.RECORD),
    /** 진행 중인 잠금과 맞지 않는 탈퇴 확정이 옴 */
    WITHDRAWAL_CONFLICT(Handling.ROOT);

    private final Handling handling;

    /** 누가 처리하는지 */
    public enum Handling {
        /** 중앙 MASTER가 청구 운영 담당자에게 배정 */
        ASSIGN,
        /** ROOT에 운영 경보 */
        ROOT,
        /** 기록만 남김 */
        RECORD
    }
}
