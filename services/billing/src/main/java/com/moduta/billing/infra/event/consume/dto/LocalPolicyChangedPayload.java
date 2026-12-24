package com.moduta.billing.infra.event.consume.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-POL-01 지자체 운영 정책 버전 전달. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LocalPolicyChangedPayload {
    private @Nullable String tenantId;
    private @Nullable Long changeNo;
    private @Nullable String versionId;
    private @Nullable OffsetDateTime effectiveAt;
    private @Nullable Integer refundDays;
    private @Nullable String refundType;
    private @Nullable List<Product> products;

    /** 이용권 상품 하나 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Product {
        private @Nullable String productCode;
        private @Nullable String productName;
        private @Nullable Integer price;
        private @Nullable Integer rideMinutes;
        private @Nullable Integer validityDays;
        private @Nullable String saleStatus;
    }
}
