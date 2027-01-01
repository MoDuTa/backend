package com.moduta.billing.application.opscase.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-21 본인 배정 건 상세. billing이 저장한 값만 있다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CaseDetailResult {
    private final String caseId;
    private final String caseType;
    private final String targetType;
    private final String targetId;
    private final @Nullable String tenantId;
    private final @Nullable String userId;
    private final String status;
    private final long assignSeq;
    private final @Nullable Map<String, @Nullable Object> detail;

    /** 원 결제. 저장한 업무를 찾지 못했거나 결제 번호를 받지 못했으면 null */
    private final @Nullable String paymentId;

    /** 결제 하나에 항목이 여럿일 수 있는 결제 건이면 null */
    private final @Nullable String paymentItemId;

    /** 차액 환불 건에만 있다 */
    private final @Nullable DiffRefundResult diffRefund;

    private final List<History> history;

    /** 차액 환불 시도 하나 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class DiffRefundResult {
        private final String rentalId;
        private final long revision;
        private final int attemptSeq;
        private final String refundReasonId;
        private final int amount;
        private final String status;
        private final @Nullable String failReason;
        private final @Nullable String declineReason;
    }

    /** 건에 한 일 하나 */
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
