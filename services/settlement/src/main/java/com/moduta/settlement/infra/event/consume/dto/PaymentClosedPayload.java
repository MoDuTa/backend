package com.moduta.settlement.infra.event.consume.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-PAY-01 결제 종료. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PaymentClosedPayload {
    private @Nullable String paymentId;
    private @Nullable String tenantId;
    private @Nullable String status;
    private @Nullable OffsetDateTime closedAt;
    private @Nullable List<@Nullable Item> items;

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Item {
        private @Nullable String paymentItemId;
        private @Nullable String itemType;
        private @Nullable Integer amount;
        private @Nullable Integer cardAmount;
        private @Nullable Integer mileageAmount;
    }
}
