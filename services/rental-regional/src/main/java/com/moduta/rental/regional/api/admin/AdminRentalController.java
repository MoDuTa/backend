package com.moduta.rental.regional.api.admin;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.rental.regional.api.admin.dto.GetRentalResponse;
import com.moduta.rental.regional.api.admin.dto.ListRentalsResponse;
import com.moduta.rental.regional.api.admin.mapper.AdminRentalApiMapper;
import com.moduta.rental.regional.application.rental.GetRental;
import com.moduta.rental.regional.application.rental.ListRentals;
import com.moduta.rental.regional.application.rental.dto.ListRentalsCommand;
import com.moduta.rental.regional.application.rental.dto.ListRentalsResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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

/** F-RNT-12 대여·반납 내역 조회. 지자체 관리자는 자기 지자체만 본다(R-RNT-13). */
@RestController
@RequestMapping("/admin/rental/rentals")
@RequiredArgsConstructor
public class AdminRentalController {

    private final ListRentals listRentals;
    private final GetRental getRental;
    private final AdminRentalApiMapper mapper;
    private final DeploymentNames names;

    /** API-RNT-13 대여·반납 내역 목록 */
    @GetMapping
    public PageResponse<ListRentalsResponse> listRentals(
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) @Nullable LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) @Nullable LocalDate to,
            @RequestParam(required = false) @Nullable String stationId,
            @RequestParam(required = false) @Nullable EndReason endReason,
            @RequestParam(required = false) @Nullable RentalStatus status,
            @RequestParam(required = false) @Nullable UsageStatus usageStatus,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            CurrentUser user) {
        checkAffiliation(user);
        ListRentalsResult result = listRentals.execute(ListRentalsCommand.builder()
                .from(from)
                .to(to)
                .stationId(stationId)
                .endReason(endReason)
                .status(status)
                .usageStatus(usageStatus)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(
                result.items().stream().map(mapper::toResponse).toList(), result.nextCursor(), result.size());
    }

    /** API-RNT-14 대여·반납 내역 상세 */
    @GetMapping("/{rentalId}")
    public ApiResponse<GetRentalResponse> getRental(@PathVariable String rentalId, CurrentUser user) {
        checkAffiliation(user);
        return ApiResponse.of(mapper.toResponse(getRental.execute(rentalId)));
    }

    private void checkAffiliation(CurrentUser user) {
        if (!names.tenantId().orElseThrow().equals(user.tenantId())) {
            throw new BusinessException(RentalErrorCode.RNT_ACCESS_DENIED);
        }
    }
}
