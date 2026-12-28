package com.moduta.payment.application.payment.dto;

import com.moduta.payment.domain.payment.ItemType;
import com.moduta.payment.domain.payment.SourceType;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-PAY-05 결제 생성 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CreatePaymentCommand {
    private final SourceType sourceType;
    private final String sourceId;
    private final String userId;
    private final String tenantId;
    private final List<Item> items;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Item {
        private final ItemType itemType;
        private final String sourceItemId;
        private final int amount;
    }
}
