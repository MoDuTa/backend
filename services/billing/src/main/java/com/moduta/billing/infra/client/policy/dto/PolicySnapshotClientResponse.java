package com.moduta.billing.infra.client.policy.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-POL-19 응답. 청구가 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PolicySnapshotClientResponse {
    private @Nullable String tenantId;
    private @Nullable Long lastChangeNo;
    private @Nullable Version currentVersion;
    private @Nullable List<Version> plannedVersions;

    /** 정책 버전 하나 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Version {
        private @Nullable String versionId;
        private @Nullable Long changeNo;
        private @Nullable OffsetDateTime effectiveAt;
        private @Nullable Integer refundDays;
        private @Nullable String refundType;
        private @Nullable List<Product> products;
    }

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
