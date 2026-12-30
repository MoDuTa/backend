package com.moduta.rental.central.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.rental.central.api.NumberPattern;
import com.moduta.rental.central.api.internal.dto.GetSlotResponse;
import com.moduta.rental.central.api.internal.dto.OccupySlotRequest;
import com.moduta.rental.central.api.internal.dto.OccupySlotResponse;
import com.moduta.rental.central.api.internal.dto.ReoccupySlotRequest;
import com.moduta.rental.central.api.internal.dto.ReoccupySlotResponse;
import com.moduta.rental.central.api.internal.mapper.InternalSlotApiMapper;
import com.moduta.rental.central.application.slot.GetSlot;
import com.moduta.rental.central.application.slot.OccupySlot;
import com.moduta.rental.central.application.slot.ReoccupySlot;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙). 해제와 요금은 이벤트로 받는다. */
@RestController
@RequestMapping("/internal/rental-history/slots/{userId}")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.RENTAL_REGIONAL)
public class InternalSlotController {

    private final GetSlot getSlot;
    private final OccupySlot occupySlot;
    private final ReoccupySlot reoccupySlot;
    private final InternalSlotApiMapper mapper;

    /** API-RNT-47 대여 가능 조회 */
    @GetMapping
    public ApiResponse<GetSlotResponse> getSlot(@PathVariable @Pattern(regexp = NumberPattern.USER_ID) String userId) {
        return ApiResponse.of(mapper.toResponse(userId, getSlot.execute(userId)));
    }

    /** API-RNT-48 자리 잡기 */
    @PostMapping("/occupations")
    public ApiResponse<OccupySlotResponse> occupySlot(
            @PathVariable @Pattern(regexp = NumberPattern.USER_ID) String userId,
            @Valid @RequestBody OccupySlotRequest request) {
        return ApiResponse.of(mapper.toResponse(occupySlot.execute(mapper.toCommand(userId, request))));
    }

    /** API-RNT-49 자리 다시 잡기 */
    @PostMapping("/reoccupations")
    public ApiResponse<ReoccupySlotResponse> reoccupySlot(
            @PathVariable @Pattern(regexp = NumberPattern.USER_ID) String userId,
            @Valid @RequestBody ReoccupySlotRequest request) {
        return ApiResponse.of(mapper.toResponse(reoccupySlot.execute(mapper.toCommand(userId, request))));
    }
}
