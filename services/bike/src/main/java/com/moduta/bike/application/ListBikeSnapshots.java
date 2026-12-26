package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.BikeSnapshots;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.persistence.DatabaseTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-BIK-08 API-BIK-17 자전거 사본 일괄 조회. */
@Service
@RequiredArgsConstructor
public class ListBikeSnapshots {
    private final BikeSnapshots snapshots;
    private final DatabaseTime databaseTime;
    private final DeploymentNames deployment;

    public PageResponse<BikeSnapshots.Asset> execute(List<String> numbers) {
        if (numbers.size() > 500) throw new BusinessException(BIK_TOO_MANY_BIKES);
        if (numbers.isEmpty()) throw new BusinessException(BIK_INVALID_REQUEST);
        numbers.forEach(BikeNumber::requireNumber);
        var local = numbers.stream()
                .filter(no -> BikeNumber.isLocalNumber(no, tenant()))
                .toList();
        return SnapshotPage.all(SnapshotPage.read(
                () -> snapshots.assets(local, databaseTime.now().atOffset(ZoneOffset.ofHours(9)))));
    }

    private String tenant() {
        return deployment.tenantId().orElseThrow().value();
    }
}
