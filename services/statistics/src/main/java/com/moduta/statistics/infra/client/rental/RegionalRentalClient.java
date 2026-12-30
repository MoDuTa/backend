package com.moduta.statistics.infra.client.rental;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-STT-04 지역 rental 내부 API(API-RNT-40·41·42) HTTP 클라이언트. */
public interface RegionalRentalClient {

    /** API-RNT-40 날짜별 종료 대여 건수 조회. */
    @GetExchange("/internal/rental/daily-rentals/counts")
    JsonNode getDailyRentalCounts(
            @RequestHeader("X-Tenant-ID") String tenantId, @RequestParam String from, @RequestParam String to);

    /** API-RNT-41 날짜별 대여 목록 조회(RECOUNT / CORRECTED). */
    @GetExchange("/internal/rental/daily-rentals")
    JsonNode getDailyRentals(
            @RequestHeader("X-Tenant-ID") String tenantId,
            @RequestParam String usage,
            @RequestParam String date,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam int size);

    /** API-RNT-42 미이용 정정 목록 조회. */
    @GetExchange("/internal/rental/daily-rentals/unused-fixes")
    JsonNode getUnusedFixes(
            @RequestHeader("X-Tenant-ID") String tenantId,
            @RequestParam String date,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam int size);
}
