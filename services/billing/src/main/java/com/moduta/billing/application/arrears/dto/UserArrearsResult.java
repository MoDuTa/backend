package com.moduta.billing.application.arrears.dto;

import com.moduta.common.core.response.PageSlice;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-BIL-09 회원 한 명의 건별 상세의 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UserArrearsResult {
    private final String userId;
    private final PageSlice<ArrearsResult, ArrearsCursor> page;
    private final UserVerification verification;
}
