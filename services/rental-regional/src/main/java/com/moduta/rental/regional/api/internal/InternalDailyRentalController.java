package com.moduta.rental.regional.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.rental.regional.api.internal.dto.CountDailyRentalsResponse;
import com.moduta.rental.regional.api.internal.dto.ListDailyRentalsResponse;
import com.moduta.rental.regional.api.internal.dto.ListUnusedFixesResponse;
import com.moduta.rental.regional.api.internal.dto.PagedDataResponse;
import com.moduta.rental.regional.api.internal.mapper.InternalDailyRentalApiMapper;
import com.moduta.rental.regional.application.daily.CountDailyRentals;
import com.moduta.rental.regional.application.daily.ListDailyRentals;
import com.moduta.rental.regional.application.daily.ListUnusedFixes;
import com.moduta.rental.regional.application.daily.dto.ListDailyRentalsResult;
import com.moduta.rental.regional.application.daily.dto.ListUnusedFixesResult;
import com.moduta.rental.regional.domain.rental.DailyUsage;
import com.moduta.rental.regional.domain.rental.DatePeriod;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-32 날짜별 대여 집계 조회 */
@RestController
@RequestMapping("/internal/rental/daily-rentals")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.STATISTICS)
public class InternalDailyRentalController {

    private final CountDailyRentals countDailyRentals;
    private final ListDailyRentals listDailyRentals;
    private final ListUnusedFixes listUnusedFixes;
    private final InternalDailyRentalApiMapper mapper;

    /** API-RNT-40 날짜별 종료 대여 건수 */
    @GetMapping("/counts")
    public ApiResponse<CountDailyRentalsResponse> countDailyRentals(
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
        return ApiResponse.of(mapper.toResponse(countDailyRentals.execute(new DatePeriod(from, to))));
    }

    /** API-RNT-41 날짜별 대여 목록 */
    @GetMapping
    @AllowedCallers({ServiceModule.STATISTICS, ServiceModule.MILEAGE})
    public PagedDataResponse<ListDailyRentalsResponse> listDailyRentals(
            @RequestParam DailyUsage usage,
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate date,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "1000") @Min(1) @Max(1000) int size) {
        ListDailyRentalsResult result = listDailyRentals.execute(usage, date, cursor, size);
        return PagedDataResponse.of(mapper.toResponse(result), result.getNextCursor(), result.getSize());
    }

    /** API-RNT-42 미이용 정정 목록 */
    @GetMapping("/unused-fixes")
    public PagedDataResponse<ListUnusedFixesResponse> listUnusedFixes(
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate date,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "1000") @Min(1) @Max(1000) int size) {
        ListUnusedFixesResult result = listUnusedFixes.execute(date, cursor, size);
        return PagedDataResponse.of(mapper.toResponse(result), result.getNextCursor(), result.getSize());
    }
}
