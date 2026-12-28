package com.moduta.mileage.api.me;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.api.me.dto.MyMileagePageResponse;
import com.moduta.mileage.api.me.dto.RentalEarnsResponse;
import com.moduta.mileage.api.me.mapper.MeMileageApiMapper;
import com.moduta.mileage.application.query.GetMyMileage;
import com.moduta.mileage.application.query.GetRentalEarns;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API-MIL-06·08 시민 내 마일리지·대여별 적립 내역 조회 컨트롤러. */
@RestController
@RequestMapping("/me/mileage")
@RequiredArgsConstructor
public class MeMileageController {

    private final GetMyMileage getMyMileage;
    private final GetRentalEarns getRentalEarns;
    private final MeMileageApiMapper mapper;

    /** API-MIL-06 내 마일리지 조회. */
    @GetMapping
    public MyMileagePageResponse getMyMileage(
            CurrentUser actor,
            @RequestParam(required = false) @Nullable String from,
            @RequestParam(required = false) @Nullable String to,
            @RequestParam(required = false) @Nullable String entryType,
            @RequestParam(required = false) @Nullable Integer size,
            @RequestParam(required = false) @Nullable String cursor) {
        GetMyMileage.Result result = getMyMileage.execute(actor, from, to, entryType, size, cursor);
        return new MyMileagePageResponse(
                mapper.toMyMileageResponse(result), new PageResponse.Page(result.nextCursor(), result.size()));
    }

    /** API-MIL-08 대여별 적립 내역 조회. */
    @GetMapping("/rentals/{rentalId}")
    public ApiResponse<RentalEarnsResponse> getRentalEarns(CurrentUser actor, @PathVariable String rentalId) {
        GetRentalEarns.Result result = getRentalEarns.execute(actor, rentalId);
        return ApiResponse.of(mapper.toRentalEarnsResponse(result));
    }
}
