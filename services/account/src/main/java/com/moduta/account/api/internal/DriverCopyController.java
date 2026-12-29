package com.moduta.account.api.internal;

import com.moduta.account.application.staff.*;
import com.moduta.common.core.response.*;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.common.web.page.CursorCodec;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;

/** F-ACC-22 사용 중인 배송기사 수 제공, F-ACC-28 배송기사 사본 대조용 조회. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/account")
public class DriverCopyController {
    private final CountActiveDrivers count;
    private final ReadDriverCopy copy;
    private final CursorCodec cursors;

    @AllowedCallers(ServiceModule.TENANT)
    @GetMapping("/tenants/{tenantId}/active-driver-count")
    public ApiResponse<CountActiveDrivers.Result> count(@PathVariable String tenantId) {
        return ApiResponse.of(count.execute(tenantId));
    }

    @AllowedCallers(ServiceModule.FIELD_OPS)
    @GetMapping("/driver-versions")
    public PageResponse<ReadDriverCopy.Version> versions(
            @RequestHeader("X-Tenant-ID") String tenant,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "1000") int size) {
        var after = cursors.decode(cursor, String.class, "driver-versions", tenant);
        var page = copy.execute(tenant, after, size);
        return PageResponse.of(page.items(), cursors.encode(page.next(), "driver-versions", tenant), size);
    }

    @AllowedCallers(ServiceModule.FIELD_OPS)
    @GetMapping("/drivers/{driverId}")
    public ApiResponse<StaffEvents.Driver> driver(
            @RequestHeader("X-Tenant-ID") String tenant, @PathVariable String driverId) {
        return ApiResponse.of(copy.execute(tenant, driverId));
    }
}
