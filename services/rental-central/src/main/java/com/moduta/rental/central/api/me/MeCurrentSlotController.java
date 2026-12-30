package com.moduta.rental.central.api.me;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.rental.central.api.me.dto.GetCurrentSlotResponse;
import com.moduta.rental.central.api.me.mapper.MeRentalHistoryApiMapper;
import com.moduta.rental.central.application.slot.GetCurrentSlot;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 7). 앱이 어느 지역에 물어볼지 정하는 데 쓴다. */
@RestController
@RequestMapping("/me/rental-history/current-slot")
@RequiredArgsConstructor
public class MeCurrentSlotController {

    private final GetCurrentSlot getCurrentSlot;
    private final MeRentalHistoryApiMapper mapper;

    /** API-RNT-23 진행 중 대여 위치. 없으면 {@code data}가 null이다. */
    @GetMapping
    public ApiResponse<Optional<GetCurrentSlotResponse>> getCurrentSlot(CurrentUser user) {
        return ApiResponse.of(getCurrentSlot.execute(user.userId()).map(mapper::toResponse));
    }
}
