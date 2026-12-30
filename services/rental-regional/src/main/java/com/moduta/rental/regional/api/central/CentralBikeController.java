package com.moduta.rental.regional.api.central;

import com.moduta.common.core.response.PageResponse;
import com.moduta.rental.regional.api.admin.dto.ListBikesResponse;
import com.moduta.rental.regional.api.admin.dto.ListUnrecoveredBikesResponse;
import com.moduta.rental.regional.api.admin.dto.ListUsageHistoriesResponse;
import com.moduta.rental.regional.api.admin.mapper.AdminBikeApiMapper;
import com.moduta.rental.regional.application.bike.ListBikes;
import com.moduta.rental.regional.application.bike.ListUnrecoveredBikes;
import com.moduta.rental.regional.application.bike.ListUsageHistories;
import com.moduta.rental.regional.application.bike.dto.ListBikesResult;
import com.moduta.rental.regional.application.bike.dto.ListUnrecoveredBikesCommand;
import com.moduta.rental.regional.application.bike.dto.ListUnrecoveredBikesResult;
import com.moduta.rental.regional.application.bike.dto.ListUsageHistoriesResult;
import com.moduta.rental.regional.domain.bike.BikeFilter;
import com.moduta.rental.regional.domain.bike.UnrecoveredReason;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-13 자전거 목록·상태 이력 조회, F-RNT-14 도난·분실 목록 조회. 중앙 관리자가 고른 지자체 하나를 읽는다(R-RNT-13). */
@RestController
@RequestMapping("/central/rental")
@RequiredArgsConstructor
public class CentralBikeController {

    private static final String BIKE_NO = "[0-9]{3}-[0-9]{6}";

    private final ListBikes listBikes;
    private final ListUsageHistories listUsageHistories;
    private final ListUnrecoveredBikes listUnrecoveredBikes;
    private final AdminBikeApiMapper mapper;

    /** API-RNT-15 자전거 목록 */
    @GetMapping("/bikes")
    public PageResponse<ListBikesResponse> listBikes(
            @RequestParam(required = false) @Pattern(regexp = BIKE_NO) @Nullable String bikeNo,
            @RequestParam(required = false) @Nullable String stationId,
            @RequestParam(required = false) @Nullable UsageStatus usageStatus,
            @RequestParam(required = false) @Nullable Boolean isSignalLost,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        ListBikesResult result =
                listBikes.execute(new BikeFilter(bikeNo, stationId, usageStatus, isSignalLost), cursor, size);
        return PageResponse.of(
                result.items().stream().map(mapper::toResponse).toList(), result.nextCursor(), result.size());
    }

    /** API-RNT-16 자전거 이용 상태 변경 이력 */
    @GetMapping("/bikes/{bikeNo}/usage-histories")
    public PageResponse<ListUsageHistoriesResponse> listUsageHistories(
            @PathVariable String bikeNo,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        ListUsageHistoriesResult result = listUsageHistories.execute(bikeNo, cursor, size);
        return PageResponse.of(
                result.items().stream().map(mapper::toResponse).toList(), result.nextCursor(), result.size());
    }

    /** API-RNT-17 도난·분실 목록 */
    @GetMapping("/unrecovered-bikes")
    public PageResponse<ListUnrecoveredBikesResponse> listUnrecoveredBikes(
            @RequestParam(required = false) @Nullable UnrecoveredReason unrecoveredReason,
            @RequestParam(required = false) @Nullable Boolean isLongUnrecovered,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) @Nullable LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) @Nullable LocalDate to,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        ListUnrecoveredBikesResult result = listUnrecoveredBikes.execute(ListUnrecoveredBikesCommand.builder()
                .unrecoveredReason(unrecoveredReason)
                .isLongUnrecovered(isLongUnrecovered)
                .from(from)
                .to(to)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(
                result.items().stream().map(mapper::toResponse).toList(), result.nextCursor(), result.size());
    }
}
