package com.moduta.mileage.infra.client.rental;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-MIL-12 지역 rental 내부 API(API-RNT-41) HTTP Interface. */
public interface RegionalRentalClient {

    /** API-RNT-41 날짜별 대여 목록 조회(FIRST_END / CORRECTED). */
    @GetExchange("/internal/rental/daily-rentals")
    JsonNode getDailyRentals(
            @RequestHeader("X-Tenant-ID") String tenantId,
            @RequestParam String usage,
            @RequestParam String date,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam int size);
}
