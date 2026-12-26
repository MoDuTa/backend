package com.moduta.station.api.admin;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.*;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.station.api.admin.dto.BeaconResponse;
import com.moduta.station.api.admin.mapper.BeaconApiMapper;
import com.moduta.station.application.beacon.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-STN-04 관할 관리자 비콘 관리. */
@RestController
@RequestMapping("/admin/station")
@RequiredArgsConstructor
public class BeaconController {
    private final DeploymentNames names;
    private final ListBeaconInstallations list;
    private final GetBeaconInstallation get;
    private final CloseInspection close;
    private final BeaconApiMapper mapper;

    public record Closure(
            @Nullable JsonNode resolution, @Nullable JsonNode memo) {}

    @GetMapping("/beacon-installations")
    public PageResponse<BeaconResponse.Item> list(
            CurrentUser user,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Nullable String size) {
        authorize(user);
        if (size != null && !size.matches("[0-9]{1,3}")) throw new BusinessException(STN_INVALID_INPUT);
        var page = list.execute(cursor, size == null ? 20 : Integer.parseInt(size));
        return PageResponse.of(page.items().stream().map(mapper::item).toList(), page.nextCursor(), page.size());
    }

    @GetMapping("/stations/{stationId}/beacon-installations")
    public ApiResponse<BeaconResponse.Detail> get(
            CurrentUser user,
            @PathVariable String stationId,
            @RequestParam(required = false) @Nullable String inspectionId) {
        authorize(user);
        return ApiResponse.of(mapper.detail(get.execute(stationId, inspectionId)));
    }

    @PostMapping("/inspections/{inspectionId}/closures")
    public ApiResponse<BeaconResponse.Result> close(
            CurrentUser user, @PathVariable String inspectionId, @RequestBody Closure request) {
        authorize(user);
        var resolution = request.resolution();
        var memo = request.memo();
        if (resolution == null || !resolution.isString() || memo == null || !memo.isString()) {
            throw new BusinessException(STN_INVALID_INPUT);
        }
        return ApiResponse.of(
                mapper.result(close.execute(inspectionId, resolution.asString(), memo.asString(), user.userId())));
    }

    private void authorize(CurrentUser user) {
        if ((user.role() != UserRole.TENANT_MASTER && user.role() != UserRole.TENANT_GENERAL)
                || !names.tenantId().orElseThrow().equals(user.tenantId())) throw new BusinessException(STN_FORBIDDEN);
    }
}
