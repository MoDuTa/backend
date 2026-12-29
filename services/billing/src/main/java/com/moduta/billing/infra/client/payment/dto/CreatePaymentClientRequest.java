package com.moduta.billing.infra.client.payment.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-PAY-07 결제 생성 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CreatePaymentClientRequest {
    private final String sourceType;
    private final String sourceId;
    private final String userId;
    private final String tenantId;
    private final List<Item> items;

    public record Item(String itemType, String sourceItemId, int amount) {}
}
