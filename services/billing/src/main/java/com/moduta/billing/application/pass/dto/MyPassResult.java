package com.moduta.billing.application.pass.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-03 내 이용권 목록 및 선택 지자체 상태 조회. 이용권이나 승계 대기 하나. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MyPassResult {
    private final MyPassPosition position;

    /** PASS 또는 SUCCESSION_WAITING */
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
    private final boolean isRefundable;
    private final @Nullable Integer expectedRefundAmount;
    private final @Nullable String refundRule;
    private final @Nullable String refundBlockReason;
    private final @Nullable LastRefund lastRefund;

    /** 가장 최근 환불 시도 */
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
