package com.moduta.rental.regional.application.anomaly.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 요금 항목 없음 건의 요금 확정 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ConfirmPendingFeeCommand {
    private final String anomalyId;
    /** 처리한 MASTER의 계정 번호 */
    private final String adminId;
    /** 중앙 MASTER가 운영 종료한 지자체의 건을 처리하는지 */
    private final boolean isCentralMaster;
    /** 적용할 운영 정책 버전 */
    private final String policyVersion;
}
