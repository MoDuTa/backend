package com.moduta.billing.domain.copy;

import com.moduta.billing.domain.copy.PolicyVersion.PartialRefund;
import org.jspecify.annotations.Nullable;

/**
 * 지금 시행 중인 정책 버전과 그 버전에 든 상품 하나.
 *
 * @param changeSeq 시민이 확인한 조건이 그대로인지 가리는 값(D-BIL-19)
 * @param refundWindowDays 미사용 환불 신청 기한(일). 첫 기본 정책은 환불 기준이 비어 있다
 * @param product 이 버전에 그 상품이 없으면 null
 */
public record CurrentPolicy(
        String policyVersion,
        long changeSeq,
        @Nullable Integer refundWindowDays,
        @Nullable PartialRefund partialRefund,
        @Nullable PassProduct product) {

    /** 상품과 환불 기준이 모두 있어 주문에 담을 조건을 정할 수 있는지. 판매 중지는 따로 본다. */
    public boolean hasTerms() {
        return product != null && refundWindowDays != null && partialRefund != null;
    }
}
