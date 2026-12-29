package com.moduta.rental.regional.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.rental.regional.api.internal.dto.CountRemainingRentalsResponse;
import com.moduta.rental.regional.api.internal.mapper.InternalClosingApiMapper;
import com.moduta.rental.regional.application.closing.CountRemainingRentals;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-29 정리 전 남은 대여 수 조회. 지자체 운영 종료 뒤 tenant의 정리 확인이 부른다. */
@RestController
@RequestMapping("/internal/rental/remaining-rentals")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.TENANT)
public class InternalClosingController {

    private final CountRemainingRentals countRemainingRentals;
    private final InternalClosingApiMapper mapper;

    /** API-RNT-43 정리 전 남은 대여 수 조회 */
    @GetMapping
    public ApiResponse<CountRemainingRentalsResponse> countRemainingRentals(@RequestParam @Min(1) long endAppliedNo) {
        return ApiResponse.of(mapper.toResponse(countRemainingRentals.execute(endAppliedNo)));
    }
}
