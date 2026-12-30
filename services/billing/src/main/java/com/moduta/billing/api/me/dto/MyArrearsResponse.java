package com.moduta.billing.api.me.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-06 내 미납 내역 조회. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MyArrearsResponse {
    private final Summary summary;
    private final List<Item> items;

    /** 전국 합계. 금액은 원 단위의 문자열이다 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Summary {
        private final String unpaidTotal;
        private final long unpaidCount;

        private final Boolean isRentalRestricted;

        private final List<TenantSummary> byTenant;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class TenantSummary {
        private final String tenantId;
        private final @Nullable String tenantName;
        private final String unpaidTotal;
        private final long unpaidCount;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Item {
        private final String arrearsId;
        private final String rentalId;
        private final String tenantId;
        private final String reason;
        private final OffsetDateTime occurredAt;
        private final int amount;
        private final String status;
        private final @Nullable String activeArrearsPaymentId;
        private final @Nullable Integer paidAmount;
        private final int refundRequestedTotal;
        private final int refundedTotal;
    }
}
