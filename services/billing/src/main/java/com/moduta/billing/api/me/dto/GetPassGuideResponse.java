package com.moduta.billing.api.me.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-04 선택 지자체의 구매·대여 안내 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetPassGuideResponse {
    private final String tenantId;
    private final boolean canPurchase;
    private final boolean canRide;
    private final List<String> blockReasons;
    private final @Nullable String passId;
    private final @Nullable String displayStatus;
    private final @Nullable OffsetDateTime expiresAt;
    private final @Nullable String pendingOrderId;

    /** 여러 건을 더한 합계라 10진 문자열이다(API 명세서 1.2). */
    private final @Nullable String unpaidTotal;
}
