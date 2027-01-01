package com.moduta.billing.api.internal.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-24의 응답과 API-BIL-25의 응답 한 줄. 두 API가 같은 결과를 같은 모양으로 답한다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SuccessionResultResponse {
    private final String successionRequestId;
    private final String outcome;
    private final @Nullable String successionId;
    private final @Nullable String initialState;
    private final @Nullable String firstSuccessionRequestId;
    private final @Nullable String withdrawalRequestId;
    private final @Nullable String rejectReason;
    private final @Nullable String holdReason;
}
