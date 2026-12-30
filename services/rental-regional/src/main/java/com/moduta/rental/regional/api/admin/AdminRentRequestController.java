package com.moduta.rental.regional.api.admin;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.rental.regional.api.admin.dto.DecideRentRequestRequest;
import com.moduta.rental.regional.api.admin.dto.DecideRentRequestResponse;
import com.moduta.rental.regional.api.admin.mapper.AdminRentRequestApiMapper;
import com.moduta.rental.regional.application.rent.DecideRentRequest;
import com.moduta.rental.regional.domain.RentalErrorCode;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-08 결과 확인 중 대여 요청 처리. 지자체 관리자는 자기 지자체만 처리한다(R-RNT-13). */
@RestController
@RequestMapping("/admin/rental/rent-requests")
@RequiredArgsConstructor
public class AdminRentRequestController {

    private final DecideRentRequest decideRentRequest;
    private final AdminRentRequestApiMapper mapper;
    private final DeploymentNames names;

    /** API-RNT-21 결과 확인 중 대여 요청 처리 */
    @PostMapping("/{rentRequestId}/decisions")
    public ApiResponse<DecideRentRequestResponse> decide(
            @PathVariable String rentRequestId,
            @Valid @RequestBody DecideRentRequestRequest request,
            CurrentUser user) {
        if (!names.tenantId().orElseThrow().equals(user.tenantId())) {
            throw new BusinessException(RentalErrorCode.RNT_ACCESS_DENIED);
        }
        return ApiResponse.of(mapper.toResponse(
                decideRentRequest.execute(mapper.toCommand(rentRequestId, user.userId(), false, request))));
    }
}
