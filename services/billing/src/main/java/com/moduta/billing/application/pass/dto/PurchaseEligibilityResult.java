package com.moduta.billing.application.pass.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-01 이용권 구매 가능 여부 확인. 살 수 없어도 사본에 있는 조건은 보여 준다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PurchaseEligibilityResult {
    private final String tenantId;
    private final String productId;
    private final boolean isPurchasable;
    private final List<String> blockReasons;

    /** 구매 요청에 그대로 넣을 변경 순서. 시행 중인 정책 버전이 없으면 null */
    private final @Nullable Long changeSeq;

    private final @Nullable String productName;
    private final @Nullable Integer price;
    private final @Nullable Integer rideMinutes;
    private final @Nullable Integer validDays;
    private final @Nullable Integer refundWindowDays;
    private final @Nullable String partialRefund;

    /** 전국 미납 합계(원). 미납으로 막혔을 때만 있다 */
    private final @Nullable Long unpaidTotal;
}
