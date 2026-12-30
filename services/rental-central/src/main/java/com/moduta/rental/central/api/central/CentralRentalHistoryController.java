package com.moduta.rental.central.api.central;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.rental.central.api.admin.dto.GetPreservedRentalResponse;
import com.moduta.rental.central.api.admin.dto.ListPreservedRentalsResponse;
import com.moduta.rental.central.api.admin.mapper.AdminRentalHistoryApiMapper;
import com.moduta.rental.central.application.history.GetPreservedRental;
import com.moduta.rental.central.application.history.ListPreservedRentals;
import com.moduta.rental.central.application.history.dto.ListPreservedRentalsCommand;
import com.moduta.rental.central.application.history.dto.ListPreservedRentalsResult;
import com.moduta.rental.central.domain.history.EndReason;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Null;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-12 대여·반납 내역 조회(조회 전환 후). 중앙 관리자가 고른 지자체 하나를 읽는다(R-RNT-13). */
@RestController
@RequestMapping("/central/rental-history/rentals")
@RequiredArgsConstructor
public class CentralRentalHistoryController {

    private final ListPreservedRentals listPreservedRentals;
    private final GetPreservedRental getPreservedRental;
    private final AdminRentalHistoryApiMapper mapper;

    /** API-RNT-26 대여·반납 내역 목록(조회 전환 후). 모두 끝난 대여라 상태 조건은 받지 않는다. */
    @GetMapping
    public PageResponse<ListPreservedRentalsResponse> listRentals(
            @RequestHeader(ModutaHeaders.TENANT_ID) TenantId tenantId,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) @Nullable LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) @Nullable LocalDate to,
            @RequestParam(required = false) @Nullable String stationId,
            @RequestParam(required = false) @Nullable EndReason endReason,
            @RequestParam(required = false) @Null @Nullable String status,
            @RequestParam(required = false) @Null @Nullable String usageStatus,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        ListPreservedRentalsResult result = listPreservedRentals.execute(ListPreservedRentalsCommand.builder()
                .tenantId(tenantId)
                .from(from)
                .to(to)
                .stationId(stationId)
                .endReason(endReason)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(
                result.items().stream().map(mapper::toResponse).toList(), result.nextCursor(), result.size());
    }

    /** API-RNT-27 대여·반납 내역 상세(조회 전환 후) */
    @GetMapping("/{rideId}")
    public ApiResponse<GetPreservedRentalResponse> getRental(
            @RequestHeader(ModutaHeaders.TENANT_ID) TenantId tenantId, @PathVariable String rideId) {
        return ApiResponse.of(mapper.toResponse(getPreservedRental.execute(tenantId, rideId)));
    }
}
