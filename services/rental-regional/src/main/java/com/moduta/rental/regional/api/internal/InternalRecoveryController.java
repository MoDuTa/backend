package com.moduta.rental.regional.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.rental.regional.api.internal.dto.ResendLostEventRequest;
import com.moduta.rental.regional.api.internal.dto.ResendLostEventResponse;
import com.moduta.rental.regional.api.internal.mapper.InternalRecoveryApiMapper;
import com.moduta.rental.regional.application.rent.ResendLostEvent;
import com.moduta.rental.regional.application.rent.dto.ResendLostEventCommand;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 8의 원래 지역 쪽). 다른 지역에서 막힌 이용자의 복구를 중앙 rental이 부른다. */
@RestController
@RequestMapping("/internal/rental/recovery-resends")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.RENTAL_CENTRAL)
public class InternalRecoveryController {

    private final ResendLostEvent resendLostEvent;
    private final InternalRecoveryApiMapper mapper;

    /** API-RNT-46 복구용 이벤트 재전송 요청 */
    @PostMapping
    public ApiResponse<ResendLostEventResponse> resendLostEvent(@Valid @RequestBody ResendLostEventRequest request) {
        ResendLostEventCommand command = mapper.toCommand(request);
        return ApiResponse.of(mapper.toResponse(resendLostEvent.execute(command), command.getReason()));
    }
}
