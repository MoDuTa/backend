package com.moduta.station.api.admin;

import static com.moduta.station.domain.StationErrorCode.STN_FORBIDDEN;
import static com.moduta.station.domain.StationErrorCode.STN_INVALID_INPUT;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.station.api.admin.dto.ChangeStationRequest;
import com.moduta.station.api.admin.dto.GetAdminStationResponse;
import com.moduta.station.api.admin.dto.ListAdminStationsResponse;
import com.moduta.station.api.admin.dto.RegisterStationRequest;
import com.moduta.station.api.admin.mapper.AdminStationReadApiMapper;
import com.moduta.station.api.admin.mapper.AdminStationWriteApiMapper;
import com.moduta.station.application.station.ChangeStation;
import com.moduta.station.application.station.GetAdminStation;
import com.moduta.station.application.station.ListAdminStations;
import com.moduta.station.application.station.RegisterStation;
import com.moduta.station.application.station.dto.RegisterStationResult;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-STN-02·03 관할 지자체 관리자 대여소 조회·변경·등록. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/station/stations")
public class AdminStationController {
    private final DeploymentNames names;
    private final AdminStationReadApiMapper read;
    private final AdminStationWriteApiMapper write;
    private final ListAdminStations listAdminStations;
    private final GetAdminStation getAdminStation;
    private final RegisterStation registerStation;
    private final ChangeStation changeStation;

    /** API-STN-04 관리 대여소 목록. */
    @GetMapping
    public PageResponse<ListAdminStationsResponse> list(
            CurrentUser user,
            @RequestParam(required = false) @Nullable String status,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Nullable String size) {
        authorize(user);
        if (size != null && !size.matches("[0-9]{1,3}")) throw new BusinessException(STN_INVALID_INPUT);
        return read.toResponse(
                listAdminStations.execute(read.toCommand(status, cursor, size == null ? null : Integer.valueOf(size))));
    }

    /** API-STN-05 관리 대여소 상세. */
    @GetMapping("/{stationId}")
    public ApiResponse<GetAdminStationResponse> get(CurrentUser user, @PathVariable String stationId) {
        authorize(user);
        return read.toResponse(getAdminStation.execute(stationId));
    }

    /** API-STN-06 정보 또는 운영 상태 변경. */
    @PatchMapping("/{stationId}")
    public ApiResponse<GetAdminStationResponse> change(
            CurrentUser user, @PathVariable String stationId, @RequestBody ChangeStationRequest request) {
        authorize(user);
        return read.toResponse(changeStation.execute(stationId, write.toCommand(request), user.userId(), user.role()));
    }

    /** API-STN-07 대여소 한 곳 등록. 재전송으로 저장된 응답은 그대로 돌려준다. */
    @PostMapping
    public ResponseEntity<?> register(
            CurrentUser user, IdempotencyKey key, @RequestBody RegisterStationRequest request) {
        authorize(user);
        var response = registerStation.execute(key, write.toCommand(request));
        Object body = response.body();
        if (body instanceof ApiResponse<?> api && api.data() instanceof RegisterStationResult result) {
            return ResponseEntity.status(response.status()).body(ApiResponse.of(write.toResponse(result)));
        }
        return ResponseEntity.status(response.status()).body(body);
    }

    private void authorize(CurrentUser user) {
        if ((user.role() != UserRole.TENANT_MASTER && user.role() != UserRole.TENANT_GENERAL)
                || !names.tenantId().orElseThrow().equals(user.tenantId())) throw new BusinessException(STN_FORBIDDEN);
    }
}
