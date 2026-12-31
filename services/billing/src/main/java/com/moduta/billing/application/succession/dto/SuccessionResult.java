package com.moduta.billing.application.succession.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-23 이용권 승계. 요청의 답과 저장 결과 조회의 답이 같은 모양이다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SuccessionResult {

    /** 물어본 반영 요청 번호 */
    private final String successionRequestId;

    /** {@code SuccessionOutcome}이나, 기록이 없으면 {@code NOT_FOUND} */
    private final String outcome;

    private final @Nullable String successionId;
    private final @Nullable String initialState;

    /** 원본이 같아 처음 건으로 봤을 때 처음 건의 번호 */
    private final @Nullable String firstSuccessionRequestId;

    private final @Nullable String withdrawalRequestId;
    private final @Nullable String rejectReason;
    private final @Nullable String holdReason;
}
