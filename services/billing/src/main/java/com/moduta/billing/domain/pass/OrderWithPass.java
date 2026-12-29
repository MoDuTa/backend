package com.moduta.billing.domain.pass;

import org.jspecify.annotations.Nullable;

/**
 * 한 시점의 구매 주문과 그 주문으로 발급한 이용권.
 *
 * @param passId 발급 전이거나 취소된 주문이면 null
 */
public record OrderWithPass(PurchaseOrder order, @Nullable String passId) {}
