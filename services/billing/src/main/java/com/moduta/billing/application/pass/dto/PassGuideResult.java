package com.moduta.billing.application.pass.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-03 내 이용권 목록 및 선택 지자체 상태 조회(A1). 선택 지자체의 구매·대여 안내. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PassGuideResult {
    private final String tenantId;
    private final boolean canPurchase;
    private final boolean canRide;
    private final List<String> blockReasons;
    private final @Nullable String passId;
    private final @Nullable String displayStatus;
    private final @Nullable OffsetDateTime expiresAt;
    private final @Nullable String pendingOrderId;

    /** 전국 미납 합계(원). 미납으로 막혔을 때만 있다 */
    private final @Nullable Long unpaidTotal;
}
