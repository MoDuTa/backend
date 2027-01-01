package com.moduta.simulator.api.ops;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.simulator.api.ops.dto.SwitchAnomalyRequest;
import com.moduta.simulator.api.ops.dto.SwitchAnomalyResponse;
import com.moduta.simulator.api.ops.mapper.OpsDeviceApiMapper;
import com.moduta.simulator.application.device.SwitchAnomaly;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-SIM-04 이상 재현. ROOT만 쓰고, 역할은 Gateway가 확인한다. */
@RestController
@RequestMapping("/ops/simulator")
@RequiredArgsConstructor
public class OpsAnomalyController {

    private final SwitchAnomaly switchAnomaly;
    private final OpsDeviceApiMapper mapper;

    /** API-SIM-06 이상 재현 켜기·끄기 */
    @PostMapping("/anomalies")
    public ApiResponse<SwitchAnomalyResponse> switchAnomaly(
            CurrentUser user, @Valid @RequestBody SwitchAnomalyRequest request) {
        return ApiResponse.of(mapper.toResponse(switchAnomaly.execute(mapper.toCommand(user.userId(), request))));
    }
}
