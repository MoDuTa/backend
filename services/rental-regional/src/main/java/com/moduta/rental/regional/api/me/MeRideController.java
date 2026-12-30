package com.moduta.rental.regional.api.me;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.rental.regional.api.me.dto.GetRideResponse;
import com.moduta.rental.regional.api.me.mapper.MeRideApiMapper;
import com.moduta.rental.regional.application.rental.GetMyRide;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-11 이용 내역 조회(조회 전환 전 상세). 시민 본인의 끝난 대여만 준다. */
@RestController
@RequestMapping("/me/rental/rides")
@RequiredArgsConstructor
public class MeRideController {

    private final GetMyRide getMyRide;
    private final MeRideApiMapper mapper;

    /** API-RNT-10 이용 내역 상세(조회 전환 전) */
    @GetMapping("/{rideId}")
    public ApiResponse<GetRideResponse> getRide(@PathVariable String rideId, CurrentUser user) {
        return ApiResponse.of(mapper.toResponse(getMyRide.execute(rideId, user.userId())));
    }
}
