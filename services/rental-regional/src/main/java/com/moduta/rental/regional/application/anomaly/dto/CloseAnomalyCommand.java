package com.moduta.rental.regional.application.anomaly.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 이상 건 확인 후 닫기 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CloseAnomalyCommand {
    private final String anomalyId;
    /** 처리한 관리자 계정 번호 */
    private final String adminId;
    /** 중앙 MASTER가 운영 종료한 지자체의 건을 처리하는지 */
    private final boolean isCentralMaster;

    private final @Nullable String memo;
}
