package com.moduta.station.api.internal;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.station.domain.StationErrorCode;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class ReadinessController {
    private final DeploymentNames names;
    private final JdbcClient jdbc;

    public record Counts(
            @Nullable Integer operatingStationCount,
            @Nullable Integer availableStationCount) {}

    @AllowedCallers(ServiceModule.TENANT)
    @GetMapping("/internal/station/readiness-checks")
    public ApiResponse<Counts> check(@RequestHeader("X-Tenant-ID") String tenant) {
        if (!names.tenantId().orElseThrow().value().equals(tenant))
            throw new BusinessException(StationErrorCode.STN_REGION_MISMATCH);
        try {
            return ApiResponse.of(jdbc.sql("""
 select count(*),count(*) filter(where not delayed and available_count>0), count(*) filter(where delayed)
 from (select i.available_count, i.station_id is null or i.conflict_revision is not null or i.required_revision is not null as delayed
 from station s left join station_inventory i using(station_id)
 where s.status='OPERATING' and exists(select 1 from beacon b where b.station_id=s.station_id and b.installed_at is not null and b.removed_at is null)) eligible
 """)
                    .query((r, i) -> new Counts(
                            r.getInt(1), r.getInt(2) == 0 && r.getInt(3) > 0 ? null : Integer.valueOf(r.getInt(2))))
                    .single());
        } catch (DataAccessException ex) {
            return ApiResponse.of(new Counts(null, null));
        }
    }
}
