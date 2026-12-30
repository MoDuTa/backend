package com.moduta.rental.central.api.me;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.rental.central.api.me.dto.GetRideResponse;
import com.moduta.rental.central.api.me.dto.ListRidesResponse;
import com.moduta.rental.central.api.me.mapper.MeRentalHistoryApiMapper;
import com.moduta.rental.central.application.history.GetMyRide;
import com.moduta.rental.central.application.history.ListMyRides;
import com.moduta.rental.central.application.history.dto.ListMyRidesCommand;
import com.moduta.rental.central.application.history.dto.ListMyRidesResult;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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

/** F-RNT-11 이용 내역 조회. 시민 본인의 끝난 대여만 준다. */
@RestController
@RequestMapping("/me/rental-history/rides")
@RequiredArgsConstructor
public class MeRentalHistoryController {

    private final ListMyRides listMyRides;
    private final GetMyRide getMyRide;
    private final MeRentalHistoryApiMapper mapper;

    /** API-RNT-24 이용 내역 목록 */
    @GetMapping
    public PageResponse<ListRidesResponse> listRides(
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) @Nullable LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) @Nullable LocalDate to,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            CurrentUser user) {
        ListMyRidesResult result = listMyRides.execute(ListMyRidesCommand.builder()
                .userId(user.userId())
                .from(from)
                .to(to)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(
                result.items().stream().map(mapper::toResponse).toList(), result.nextCursor(), result.size());
    }

    /** API-RNT-25 이용 내역 상세(조회 전환 후) */
    @GetMapping("/{rideId}")
    public ApiResponse<GetRideResponse> getRide(
            @RequestHeader(ModutaHeaders.TENANT_ID) TenantId tenantId, @PathVariable String rideId, CurrentUser user) {
        return ApiResponse.of(mapper.toResponse(getMyRide.execute(tenantId, rideId, user.userId())));
    }
}
