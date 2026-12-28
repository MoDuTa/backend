package com.moduta.fieldops.api.admin;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_ACCESS_DENIED;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.*;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.fieldops.api.admin.dto.AdminRequest;
import com.moduta.fieldops.api.admin.dto.AdminResponse.*;
import com.moduta.fieldops.api.admin.mapper.AdminApiMapper;
import com.moduta.fieldops.application.admin.*;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;

/** F-FOP-01·02·04 지자체 관리자 센터 권역, 기사 소속, 재배치 출발 시간 관리. */
@RestController
@RequestMapping("/admin/field-ops")
@RequiredArgsConstructor
public class FieldOpsAdminController {
    private final DeploymentNames names;
    private final AdminApiMapper mapper;
    private final ListCenters centers;
    private final GetCenter detail;
    private final ListAreas areas;
    private final ReplaceRegions replace;
    private final ListDrivers drivers;
    private final AssignDriver assign;
    private final GetDepartureTimes departureTimes;
    private final ReplaceDepartureTimes replaceDepartureTimes;

    @GetMapping("/centers")
    public PageResponse<Summary> centers(CurrentUser user, @RequestParam(required = false) @Nullable String useStatus) {
        authorize(user);
        var rows = centers.execute(useStatus).stream().map(mapper::toResponse).toList();
        return PageResponse.of(rows, null, rows.size());
    }

    @GetMapping("/centers/{centerId}")
    public ApiResponse<Detail> detail(CurrentUser user, @PathVariable String centerId) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(detail.execute(center(centerId))));
    }

    @GetMapping("/admin-areas")
    public PageResponse<Area> areas(CurrentUser user, @RequestParam(required = false) @Nullable String isActive) {
        authorize(user);
        var rows =
                areas.execute(flag(isActive)).stream().map(mapper::toResponse).toList();
        return PageResponse.of(rows, null, rows.size());
    }

    @PutMapping("/centers/{centerId}/regions")
    public ApiResponse<Saved> replace(
            CurrentUser user, @PathVariable String centerId, @RequestBody AdminRequest.Replace request) {
        authorize(user);
        var input = request.regions();
        if (input == null || input.stream().anyMatch(Objects::isNull)) throw new BusinessException(FOP_INVALID_INPUT);
        return ApiResponse.of(
                mapper.toResponse(replace.execute(center(centerId), mapper.toSelections(input), user.userId())));
    }

    @GetMapping("/drivers")
    public PageResponse<Driver> drivers(
            CurrentUser user,
            @RequestParam(required = false) @Nullable String centerId,
            @RequestParam(required = false) @Nullable String isWorking,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Nullable String size) {
        authorize(user);
        if (size != null && !size.matches("[1-9][0-9]?")) throw new BusinessException(FOP_INVALID_INPUT);
        var page = drivers.execute(
                centerId == null ? null : center(centerId),
                flag(isWorking),
                cursor,
                size == null ? 20 : Integer.parseInt(size));
        return PageResponse.of(page.items().stream().map(mapper::toResponse).toList(), page.nextKey(), page.size());
    }

    @PatchMapping("/drivers/{driverId}/center")
    public ApiResponse<Assigned> assign(
            CurrentUser user, @PathVariable String driverId, @RequestBody AdminRequest.Assign request) {
        authorize(user);
        if (driverId.isBlank() || driverId.length() > 40) throw new BusinessException(FOP_INVALID_INPUT);
        return ApiResponse.of(mapper.toResponse(assign.execute(driverId, center(request.centerId()), user.userId())));
    }

    /** API-FOP-41 재배치 출발 시간 조회. */
    @GetMapping("/departure-times")
    public ApiResponse<DepartureTimes> departureTimes(CurrentUser user) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(departureTimes.execute()));
    }

    /** API-FOP-42 재배치 출발 시간 설정·수정. */
    @PutMapping("/departure-times")
    public ApiResponse<DepartureTimes> replaceDepartureTimes(
            CurrentUser user, @RequestBody AdminRequest.DepartureTimes request) {
        authorize(user);
        return ApiResponse.of(
                mapper.toResponse(replaceDepartureTimes.execute(request.departureTimes(), user.userId())));
    }

    private void authorize(CurrentUser user) {
        if ((user.role() != UserRole.TENANT_MASTER && user.role() != UserRole.TENANT_GENERAL)
                || !names.tenantId().orElseThrow().equals(user.tenantId()))
            throw new BusinessException(FOP_ACCESS_DENIED);
    }

    private static String center(@Nullable String id) {
        if (id == null || !id.matches("[a-f0-9]{8}-[a-f0-9]{4}-7[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}"))
            throw new BusinessException(FOP_INVALID_INPUT);
        return id;
    }

    private static @Nullable Boolean flag(@Nullable String value) {
        if (value == null) return null;
        if (!value.equals("true") && !value.equals("false")) throw new BusinessException(FOP_INVALID_INPUT);
        return Boolean.valueOf(value);
    }
}
