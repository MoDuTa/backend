package com.moduta.station.application.stock;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.domain.StationErrorCode;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-STN-07 운영 준비 점검 */
@org.springframework.stereotype.Service
@RequiredArgsConstructor
public class CheckReadiness {
    private final DeploymentNames names;
    private final JdbcClient jdbc;

    public record Counts(
            @Nullable Integer operatingStationCount,
            @Nullable Integer availableStationCount) {}

    public Counts execute(String tenant) {
        if (!names.tenantId().orElseThrow().value().equals(tenant))
            throw new BusinessException(StationErrorCode.STN_FORBIDDEN);
        try {
            return jdbc.sql("""
 select count(*),count(*) filter(where not delayed and available_count>0), count(*) filter(where delayed)
 from (select i.available_count, i.station_id is null or i.conflict_revision is not null or i.required_revision is not null as delayed
 from station s left join station_inventory i using(station_id)
 where s.status='OPERATING' and exists(select 1 from beacon b where b.station_id=s.station_id and b.installed_at is not null and b.removed_at is null)) eligible
 """)
                    .query((r, i) -> new Counts(
                            r.getInt(1), r.getInt(2) == 0 && r.getInt(3) > 0 ? null : Integer.valueOf(r.getInt(2))))
                    .single();
        } catch (DataAccessException ex) {
            return new Counts(null, null);
        }
    }
}
