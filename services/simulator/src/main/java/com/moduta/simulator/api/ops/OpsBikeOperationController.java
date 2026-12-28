package com.moduta.simulator.api.ops;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.simulator.api.ops.dto.OperateBikeRequest;
import com.moduta.simulator.api.ops.dto.OperateBikeResponse;
import com.moduta.simulator.api.ops.mapper.OpsDeviceApiMapper;
import com.moduta.simulator.application.device.OperateBike;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-SIM-03 가상 자전거 옮기기·잠그기. ROOT만 쓰고, 역할은 Gateway가 확인한다. */
@RestController
@RequestMapping("/ops/simulator/bikes")
@RequiredArgsConstructor
public class OpsBikeOperationController {

    private final OperateBike operateBike;
    private final OpsDeviceApiMapper mapper;

    /** API-SIM-05 가상 자전거 옮기기·잠그기 */
    @PostMapping("/{bikeNo}/operations")
    public ApiResponse<OperateBikeResponse> operateBike(
            CurrentUser user,
            @PathVariable @Pattern(regexp = "[0-9]{3}-[0-9]{6}") String bikeNo,
            @Valid @RequestBody OperateBikeRequest request) {
        return ApiResponse.of(mapper.toResponse(operateBike.execute(mapper.toCommand(user.userId(), bikeNo, request))));
    }
}
