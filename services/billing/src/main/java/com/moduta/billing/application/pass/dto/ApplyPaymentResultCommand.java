package com.moduta.billing.application.pass.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-18 결제 종료와 청구 반영. payment가 알려 준 결제의 최종 결과. 이용권 구매와 미납 납부가 함께 쓴다. */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyPaymentResultCommand {
    private final String paymentId;

    /** 원 업무 번호. 구매 주문 번호나 미납 결제 요청 번호 */
    private final String sourceId;

    private final String userId;
    private final String tenantId;
    private final PaymentOutcome outcome;
    private final OffsetDateTime closedAt;
    private final List<Item> items;

    /**
     * payment가 준 값으로 만든다. 결제 생성의 응답과 EV-PAY-01이 같은 필드를 쓴다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static ApplyPaymentResultCommand of(
            @Nullable String paymentId,
            @Nullable String sourceId,
            @Nullable String userId,
            @Nullable String tenantId,
            @Nullable String status,
            @Nullable OffsetDateTime closedAt,
            @Nullable List<Item> items) {
        if (closedAt == null || items == null) {
            throw new IllegalArgumentException("끝난 결제의 종료 시각이나 항목이 없습니다: " + paymentId);
        }
        return new ApplyPaymentResultCommand(
                requireText(paymentId, "결제 번호"),
                requireText(sourceId, "원 업무 번호"),
                requireText(userId, "회원 번호"),
                requireText(tenantId, "지자체 번호"),
                PaymentOutcome.valueOf(requireText(status, "결제 상태")),
                closedAt,
                List.copyOf(items));
    }

    /** 결제 항목. 이용권 구매는 이용권 하나, 미납 납부는 미납마다 하나다. */
    public record Item(String paymentItemId, String itemType, String sourceItemId, int amount) {

        /**
         * payment가 준 값으로 만든다.
         *
         * @throws IllegalArgumentException 계약과 다른 값일 때
         */
        public static Item of(
                @Nullable String paymentItemId,
                @Nullable String itemType,
                @Nullable String sourceItemId,
                @Nullable Integer amount) {
            if (amount == null) {
                throw new IllegalArgumentException("결제 항목의 금액이 없습니다: " + paymentItemId);
            }
            return new Item(
                    requireText(paymentItemId, "결제 항목 번호"),
                    requireText(itemType, "결제 항목의 종류"),
                    requireText(sourceItemId, "원 업무 항목 번호"),
                    amount);
        }
    }

    private static String requireText(@Nullable String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("결제 결과의 값이 계약과 다릅니다. 빠진 값: " + name);
        }
        return value;
    }
}
