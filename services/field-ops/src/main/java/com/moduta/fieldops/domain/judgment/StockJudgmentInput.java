package com.moduta.fieldops.domain.judgment;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** F-FOP-09 대여소 일반 재배치 판단 입력(R-FOP-04). */
public record StockJudgmentInput(
        int availableCount,
        int rackCount,
        long centerLastPolicySeq,
        @Nullable StockBasis basis,
        @Nullable TruckTargetSnapshot target,
        int pendingDeployQty,
        int pendingCollectQty,
        OffsetDateTime now) {

    public StockJudgmentInput {
        if (availableCount < 0) {
            throw new IllegalArgumentException("availableCount must be >= 0");
        }
        if (rackCount < 0) {
            throw new IllegalArgumentException("rackCount must be >= 0");
        }
        if (centerLastPolicySeq < 0) {
            throw new IllegalArgumentException("centerLastPolicySeq must be >= 0");
        }
        if (pendingDeployQty < 0 || pendingCollectQty < 0) {
            throw new IllegalArgumentException("pending quantities must be >= 0");
        }
    }

    public record StockBasis(
            String aiPlanId,
            int minQty,
            int targetQty,
            int maxQty,
            boolean policyApplied,
            OffsetDateTime windowStart,
            OffsetDateTime windowEnd) {}

    public record TruckTargetSnapshot(
            String aiPlanId,
            long policySeq,
            @Nullable String direction,
            @Nullable Integer targetStock,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil) {}
}
