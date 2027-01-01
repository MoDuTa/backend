package com.moduta.station.application.stock;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.domain.StationErrorCode;
import com.moduta.station.domain.station.StationStockRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;

/** F-STN-07 운영 준비 점검 */
@org.springframework.stereotype.Service
@RequiredArgsConstructor
public class CheckReadiness {
    private final DeploymentNames names;
    private final StationStockRepository repository;

    public record Counts(
            @Nullable Integer operatingStationCount,
            @Nullable Integer availableStationCount) {}

    public Counts execute(String tenant) {
        if (!names.tenantId().orElseThrow().value().equals(tenant))
            throw new BusinessException(StationErrorCode.STN_FORBIDDEN);
        try {
            return repository.readiness((r, i) ->
                    new Counts(r.getInt(1), r.getInt(2) == 0 && r.getInt(3) > 0 ? null : Integer.valueOf(r.getInt(2))));
        } catch (DataAccessException ex) {
            return new Counts(null, null);
        }
    }
}
