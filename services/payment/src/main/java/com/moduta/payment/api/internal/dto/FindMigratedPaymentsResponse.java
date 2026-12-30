package com.moduta.payment.api.internal.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-16 기존 서비스 결제 저장 결과 조회 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class FindMigratedPaymentsResponse {
    private final List<Item> items;

    /** 반영 요청 번호 하나의 결과 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Item {
        private final String reflectRequestId;
        private final String outcome;
        private final @Nullable String paymentId;
        private final @Nullable MigratedPaymentResponse saved;
    }
}
