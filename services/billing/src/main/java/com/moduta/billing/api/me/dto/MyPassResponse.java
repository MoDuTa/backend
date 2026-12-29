package com.moduta.billing.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-03 내 이용권 목록의 한 건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MyPassResponse {
    private final String entryType;
    private final @Nullable String passId;
    private final @Nullable String successionId;
    private final String tenantId;
    private final @Nullable String tenantName;
    private final String issueType;
    private final String productName;
    private final int price;
    private final int rideMinutes;
    private final int validDays;
    private final @Nullable String status;
    private final String displayStatus;
    private final List<String> displayReasons;
    private final @Nullable OffsetDateTime issuedAt;
    private final @Nullable OffsetDateTime startedAt;
    private final @Nullable OffsetDateTime expiresAt;

    @JsonProperty("isRefundable")
    private final boolean refundable;

    private final @Nullable Integer expectedRefundAmount;
    private final @Nullable String refundRule;
    private final @Nullable String refundBlockReason;
    private final @Nullable LastRefund lastRefund;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class LastRefund {
        private final String refundAttemptId;
        private final String status;
        private final int amount;
        private final String refundRule;
        private final @Nullable Integer cardCancelAmount;
        private final @Nullable Integer mileageRestoreAmount;
    }
}
