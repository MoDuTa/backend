package com.moduta.rental.central.application.history.dto;

import com.moduta.rental.central.domain.handover.HandoverRound;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 상세 조회처의 전환이나 되돌림 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SwitchHandoverCommand {
    /** 근거가 되는 검증 차수 */
    private final HandoverRound round;

    private final Action action;
    /** 담당자의 계정 번호 */
    private final String operatorId;

    public enum Action {
        /** 조회 전환 */
        SWITCH,
        /** 검증 무효와 전환 되돌림 */
        INVALIDATE
    }
}
