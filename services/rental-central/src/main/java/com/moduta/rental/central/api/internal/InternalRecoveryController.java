package com.moduta.rental.central.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.rental.central.api.internal.dto.AcceptRecoveryRequest;
import com.moduta.rental.central.api.internal.dto.AcceptRecoveryResponse;
import com.moduta.rental.central.api.internal.mapper.InternalSlotApiMapper;
import com.moduta.rental.central.application.slot.AcceptRecovery;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 8 다른 지역 건 복구) */
@RestController
@RequestMapping("/internal/rental-history/recovery-requests")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.RENTAL_REGIONAL)
public class InternalRecoveryController {

    private final AcceptRecovery acceptRecovery;
    private final InternalSlotApiMapper mapper;

    /** API-RNT-50 다른 지역 건 복구 요청. 막고 있는 건과 다른 요청이어도 접수한 것으로 답한다(E7). */
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<AcceptRecoveryResponse> acceptRecovery(@Valid @RequestBody AcceptRecoveryRequest request) {
        acceptRecovery.execute(mapper.toCommand(request));
        return ApiResponse.of(new AcceptRecoveryResponse());
    }
}
