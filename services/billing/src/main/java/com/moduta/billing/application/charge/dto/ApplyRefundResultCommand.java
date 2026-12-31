package com.moduta.billing.application.charge.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-19 환불 최종 결과 반영. payment가 알려 준 환불의 최종 결과. */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyRefundResultCommand {
    private final String refundReasonId;

    /** 원 결제와 그 항목 */
    private final String paymentId;

    private final String paymentItemId;

    /** 환불 요청의 응답과 EV-PAY-03에는 없다 */
    private final @Nullable String userId;

    /** 환불 요청의 응답에는 없다 */
    private final @Nullable String tenantId;

    private final Outcome outcome;

    /** 환불 요청의 응답이 아니라 이벤트로 받은 결과인지 */
    private final boolean isFromEvent;

    /** 확정된 결과 */
    public sealed interface Outcome permits Completed, Failed {}

    /** 환불됨. 카드 취소액과 마일리지 복구액의 합이 환불 금액이다. */
    public record Completed(
            String paymentRefundId,
            int amount,
            int cardCancelAmount,
            int mileageRestoreAmount,
            OffsetDateTime completedAt)
            implements Outcome {

        /**
         * payment가 준 값으로 만든다.
         *
         * @throws IllegalArgumentException 계약과 다른 값일 때
         */
        public static Completed of(
                @Nullable String paymentRefundId,
                @Nullable Integer amount,
                @Nullable Integer cardCancelAmount,
                @Nullable Integer mileageRestoreAmount,
                @Nullable OffsetDateTime completedAt) {
            if (amount == null || cardCancelAmount == null || mileageRestoreAmount == null || completedAt == null) {
                throw new IllegalArgumentException("완료된 환불의 금액이나 시각이 없습니다: " + paymentRefundId);
            }
            return new Completed(
                    requireText(paymentRefundId, "환불 번호"), amount, cardCancelAmount, mileageRestoreAmount, completedAt);
        }

        /** 이 금액을 카드와 마일리지로 나눠 모두 돌려줬는지 */
        public boolean isRefundOf(int expected) {
            return amount == expected
                    && cardCancelAmount >= 0
                    && mileageRestoreAmount >= 0
                    && (long) cardCancelAmount + mileageRestoreAmount == expected;
        }
    }

    /**
     * 환불하지 못함.
     *
     * @param paymentRefundId payment가 환불을 만들지 않고 거절했으면 null
     * @param declineReason 카드 취소가 거절된 사유. payment가 주지 않았으면 null
     */
    public record Failed(
            @Nullable String paymentRefundId,
            String failReason,
            @Nullable String declineReason) implements Outcome {

        /**
         * payment가 준 값으로 만든다.
         *
         * @throws IllegalArgumentException 계약과 다른 값일 때
         */
        public static Failed of(
                @Nullable String paymentRefundId, @Nullable String failReason, @Nullable String declineReason) {
            return new Failed(
                    requireText(paymentRefundId, "환불 번호"), requireText(failReason, "환불 실패 사유"), declineReason);
        }

        /** 요청을 받지 않겠다고 답한 오류 코드로 만든다. */
        public static Failed rejected(String errorCode) {
            return new Failed(null, errorCode, null);
        }
    }

    /**
     * 환불 요청의 응답으로 만든다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static ApplyRefundResultCommand of(
            @Nullable String refundReasonId,
            @Nullable String paymentId,
            @Nullable String paymentItemId,
            @Nullable String userId,
            @Nullable String tenantId,
            Outcome outcome) {
        return create(refundReasonId, paymentId, paymentItemId, userId, tenantId, outcome, false);
    }

    /**
     * EV-PAY-02·03으로 만든다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static ApplyRefundResultCommand fromEvent(
            @Nullable String refundReasonId,
            @Nullable String paymentId,
            @Nullable String paymentItemId,
            @Nullable String userId,
            @Nullable String tenantId,
            Outcome outcome) {
        return create(refundReasonId, paymentId, paymentItemId, userId, tenantId, outcome, true);
    }

    private static ApplyRefundResultCommand create(
            @Nullable String refundReasonId,
            @Nullable String paymentId,
            @Nullable String paymentItemId,
            @Nullable String userId,
            @Nullable String tenantId,
            Outcome outcome,
            boolean isFromEvent) {
        return new ApplyRefundResultCommand(
                requireText(refundReasonId, "환불 사유 번호"),
                requireText(paymentId, "결제 번호"),
                requireText(paymentItemId, "결제 항목 번호"),
                userId,
                tenantId,
                outcome,
                isFromEvent);
    }

    private static String requireText(@Nullable String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("환불 결과의 값이 계약과 다릅니다. 빠진 값: " + name);
        }
        return value;
    }
}
