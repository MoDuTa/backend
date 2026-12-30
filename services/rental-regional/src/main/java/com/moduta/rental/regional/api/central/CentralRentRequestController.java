package com.moduta.rental.regional.api.central;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.rental.regional.api.admin.dto.DecideRentRequestRequest;
import com.moduta.rental.regional.api.admin.dto.DecideRentRequestResponse;
import com.moduta.rental.regional.api.admin.mapper.AdminRentRequestApiMapper;
import com.moduta.rental.regional.application.rent.DecideRentRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-08 결과 확인 중 대여 요청 처리. 운영 종료한 지자체의 남은 요청을 중앙 MASTER가 처리한다(R-RNT-13). */
@RestController
@RequestMapping("/central/rental/rent-requests")
@RequiredArgsConstructor
public class CentralRentRequestController {

    private final DecideRentRequest decideRentRequest;
    private final AdminRentRequestApiMapper mapper;

    /** API-RNT-21 결과 확인 중 대여 요청 처리 */
    @PostMapping("/{rentRequestId}/decisions")
    public ApiResponse<DecideRentRequestResponse> decide(
            @PathVariable String rentRequestId,
            @Valid @RequestBody DecideRentRequestRequest request,
            CurrentUser user) {
        return ApiResponse.of(mapper.toResponse(
                decideRentRequest.execute(mapper.toCommand(rentRequestId, user.userId(), true, request))));
    }
}
