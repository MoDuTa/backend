package com.moduta.billing.application.pass.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-03 내 이용권 목록 및 선택 지자체 상태 조회. 목록 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListMyPassesQuery {
    private final String userId;

    /** 정하지 않으면 전국 */
    private final @Nullable String tenantId;

    private final MyPassScope scope;
    private final @Nullable MyPassPosition after;
    private final int size;
}
