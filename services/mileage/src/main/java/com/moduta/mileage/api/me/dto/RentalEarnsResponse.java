package com.moduta.mileage.api.me.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Getter;

/** API-MIL-08 대여별 적립 내역 조회 응답. */
@Getter
@Builder
public class RentalEarnsResponse {

    private final String rentalId;
    private final int totalAmount;
    private final List<EarnItem> earns;

    @Getter
    @Builder
    public static class EarnItem {
        private final String earnSide;
        private final int amount;
        private final String stationId;
        private final OffsetDateTime occurredAt;
    }
}
