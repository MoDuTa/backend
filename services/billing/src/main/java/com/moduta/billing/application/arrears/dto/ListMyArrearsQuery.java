package com.moduta.billing.application.arrears.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-05 내 미납 내역 조회. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListMyArrearsQuery {
    private final String userId;

    /** 정하지 않으면 전국 */
    private final @Nullable String tenantId;

    private final ArrearsScope scope;
    private final @Nullable ArrearsCursor after;
    private final int size;
}
