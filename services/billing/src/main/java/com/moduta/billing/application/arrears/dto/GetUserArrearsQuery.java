package com.moduta.billing.application.arrears.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-09 지자체 이용자 미납 현황과 미수금 조회. 회원 한 명의 건별 상세. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetUserArrearsQuery {
    /** 요청한 관리자의 소속 지자체 */
    private final String tenantId;

    private final String userId;
    private final ArrearsScope scope;
    private final @Nullable ArrearsCursor after;
    private final int size;
}
