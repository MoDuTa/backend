package com.moduta.rental.regional.application.handover.dto;

/**
 * 조회 전환이나 검증 무효의 요청
 *
 * @param operatorId 실행한 담당자의 계정 번호
 */
public record SwitchHandoverCommand(Action action, int verifyRound, String operatorId) {

    /** 할 일 */
    public enum Action {
        /** 조회 전환 */
        SWITCH,
        /** 검증을 무효로 하고 전환을 되돌림 */
        INVALIDATE
    }
}
