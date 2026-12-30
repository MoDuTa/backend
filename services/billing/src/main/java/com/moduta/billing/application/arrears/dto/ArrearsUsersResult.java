package com.moduta.billing.application.arrears.dto;

import com.moduta.common.core.response.PageSlice;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-BIL-09 지자체 이용자별 미납의 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ArrearsUsersResult {
    private final ReceivableResult receivable;
    private final PageSlice<ArrearsUserResult, ArrearsUserCursor> page;
    private final UserVerification verification;
}
