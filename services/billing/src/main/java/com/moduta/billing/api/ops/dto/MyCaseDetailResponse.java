package com.moduta.billing.api.ops.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-17 본인 배정 건 상세. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MyCaseDetailResponse {
    private final String caseId;
    private final String caseType;
    private final String targetType;
    private final String targetId;
    private final @Nullable String tenantId;
    private final @Nullable String userId;
    private final String status;
    private final long assignSeq;
    private final @Nullable Map<String, @Nullable Object> detail;
    private final @Nullable String paymentId;
    private final @Nullable String paymentItemId;
    private final @Nullable DiffRefund diffRefund;
    private final List<History> history;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class DiffRefund {
        private final String rentalId;
        private final long revision;
        private final int attemptSeq;
        private final String refundReasonId;
        private final int amount;
        private final String status;
        private final @Nullable String failReason;
        private final @Nullable String declineReason;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class History {
        private final String action;
        private final String actorType;
        private final @Nullable String actorId;
        private final @Nullable String reason;
        private final @Nullable String checkResult;
        private final OffsetDateTime occurredAt;
    }
}
