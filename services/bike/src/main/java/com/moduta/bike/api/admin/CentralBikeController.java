package com.moduta.bike.api.admin;

import com.moduta.bike.application.GetBike;
import com.moduta.bike.application.ListBikes;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

/** F-BIK-02 중앙 관리자의 지정 지역 상태·사유 읽기 전용 조회. */
@RestController
@RequestMapping("/central/bike/bikes")
@RequiredArgsConstructor
public class CentralBikeController {
    private final BikeAccess access;
    private final BikeReadApiMapper mapper;
    private final ListBikes listBikes;
    private final GetBike getBike;

    @GetMapping
    public PageResponse<BikeResponses.Central> list(
            CurrentUser user, @RequestParam MultiValueMap<String, String> query) {
        access.central(user);
        var result = listBikes.execute(BikeAdminInput.query(query, true), true);
        return PageResponse.of(
                result.items().stream().map(mapper::toCentral).toList(), result.nextCursor(), result.size());
    }

    @GetMapping("/{bikeRef}")
    public ApiResponse<BikeResponses.Central> detail(CurrentUser user, @PathVariable String bikeRef) {
        access.central(user);
        return ApiResponse.of(mapper.toCentral(getBike.execute(bikeRef, true).item()));
    }
}
