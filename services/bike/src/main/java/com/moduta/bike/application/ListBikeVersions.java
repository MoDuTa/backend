package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.BikeSnapshots;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageResponse;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-BIK-08 API-BIK-16 자전거 번호·버전 조회. */
@Service
@RequiredArgsConstructor
public class ListBikeVersions {
    private final BikeSnapshots snapshots;
    private final DeploymentNames deployment;

    public PageResponse<BikeSnapshots.Version> execute(@Nullable String cursor, int size) {
        if (size < 1 || size > 5000) throw new BusinessException(BIK_INVALID_REQUEST);
        if (cursor != null && !BikeNumber.isLocalNumber(cursor, tenant()))
            throw new BusinessException(BIK_INVALID_CURSOR);
        var rows = SnapshotPage.read(() -> snapshots.versions(cursor == null ? "" : cursor, size + 1));
        if (rows.size() <= size) return PageResponse.of(rows, null, size);
        return PageResponse.of(rows.subList(0, size), rows.get(size - 1).bikeNo(), size);
    }

    private String tenant() {
        return deployment.tenantId().orElseThrow().value();
    }
}
