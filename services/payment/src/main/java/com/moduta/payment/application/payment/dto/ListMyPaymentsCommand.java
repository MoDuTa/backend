package com.moduta.payment.application.payment.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-PAY-03 내 결제·환불 내역 조회. 날짜를 넣지 않으면 최근 3개월 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListMyPaymentsCommand {
    private final String userId;
    private final @Nullable String from;
    private final @Nullable String to;
    private final @Nullable String cursor;
    private final int size;
}
