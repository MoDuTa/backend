package com.moduta.billing.application.arrears.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-09 지자체 이용자 미납 현황과 미수금 조회. 이용자별 미납. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListArrearsUsersQuery {
    /** 요청한 관리자의 소속 지자체 */
    private final String tenantId;

    /** 찾을 회원 번호. 정하지 않으면 모든 이용자 */
    private final @Nullable String userId;

    private final ArrearsScope scope;
    private final @Nullable ArrearsUserCursor after;
    private final int size;
}
