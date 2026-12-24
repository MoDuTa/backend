package com.moduta.simulator.api.ops;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.simulator.api.ops.dto.PlaceBikesRequest;
import com.moduta.simulator.api.ops.dto.PlaceBikesResponse;
import com.moduta.simulator.api.ops.dto.PlaceTenantBikesRequest;
import com.moduta.simulator.api.ops.dto.PlaceTenantBikesResponse;
import com.moduta.simulator.api.ops.mapper.OpsDeviceApiMapper;
import com.moduta.simulator.application.device.PlaceBikes;
import com.moduta.simulator.application.device.PlaceTenantBikes;
import jakarta.validation.Valid;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-SIM-02 가상 자전거 놓기. ROOT만 쓰고, 역할은 Gateway가 확인한다. */
@RestController
@RequestMapping("/ops/simulator")
@RequiredArgsConstructor
public class OpsPlacementController {

    private final PlaceBikes placeBikes;
    private final PlaceTenantBikes placeTenantBikes;
    private final OpsDeviceApiMapper mapper;

    /** API-SIM-03 자전거 목록 놓기 */
    @PostMapping("/placements")
    public ApiResponse<PlaceBikesResponse> placeBikes(CurrentUser user, @Valid @RequestBody PlaceBikesRequest request) {
        return ApiResponse.of(mapper.toResponse(placeBikes.execute(mapper.toCommand(user.userId(), request))));
    }

    /** API-SIM-04 지자체 일괄 놓기 */
    @PostMapping("/bulk-placements")
    public ApiResponse<PlaceTenantBikesResponse> placeTenantBikes(
            CurrentUser user, @Valid @RequestBody PlaceTenantBikesRequest request) {
        return ApiResponse.of(mapper.toResponse(
                placeTenantBikes.execute(user.userId(), Objects.requireNonNull(request.getTenantId()))));
    }
}
