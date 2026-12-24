package com.moduta.rental.regional.infra.client.bike;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.response.PageResponse;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.SnapshotBatch;
import com.moduta.rental.regional.application.port.VersionPage;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import com.moduta.rental.regional.infra.client.ContractRows;
import com.moduta.rental.regional.infra.client.bike.dto.BikeSnapshotClientResponse;
import com.moduta.rental.regional.infra.client.bike.dto.BikeVersionClientResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 같은 지역 bike의 사본 대조용 조회(API-BIK-16·17). 다른 지자체의 자전거나 계약과 다른 값은 그 줄만 뺀다. */
@Component
@RequiredArgsConstructor
class BikeClientAdapter implements BikePort {

    private final BikeClient client;
    private final DeploymentNames names;

    @Override
    public VersionPage listVersions(@Nullable String cursor) {
        PageResponse<BikeVersionClientResponse> response = client.listVersions(cursor);
        Map<String, Long> versions = new LinkedHashMap<>();
        int rejectedCount = ContractRows.read(response.data(), row -> {
            @Nullable Long version = row.getBikeVersion();
            String bikeNo = BikeSnapshot.requireVersioned(tenantId(), row.getBikeNo(), version);
            versions.put(bikeNo, version == null ? 0 : version);
        });
        return new VersionPage(versions, response.page().nextCursor(), rejectedCount);
    }

    @Override
    public SnapshotBatch<BikeSnapshot> getSnapshots(List<String> bikeNos) {
        List<BikeSnapshot> snapshots = new ArrayList<>();
        int rejectedCount = ContractRows.read(
                client.getSnapshots(String.join(",", bikeNos)).data(), row -> snapshots.add(toSnapshot(row)));
        return new SnapshotBatch<>(snapshots, rejectedCount);
    }

    private BikeSnapshot toSnapshot(BikeSnapshotClientResponse row) {
        if (!tenantId().equals(row.getTenantId())) {
            throw new IllegalArgumentException("다른 지자체의 자전거가 왔습니다: " + row.getBikeNo());
        }
        @Nullable List<BikeSnapshotClientResponse.@Nullable Reason> reasons = row.getReasons();
        return BikeSnapshot.of(
                tenantId(),
                row.getBikeNo(),
                row.getBikeVersion(),
                row.getOperationStatus(),
                row.getCurrentPublicKey(),
                row.getPreviousPublicKey(),
                row.getPreviousKeyExpiresAt(),
                reasons == null
                        ? null
                        : reasons.stream().map(BikeClientAdapter::toReason).toList());
    }

    private static BikeSnapshot.Reason toReason(BikeSnapshotClientResponse.@Nullable Reason reason) {
        if (reason == null) {
            throw new IllegalArgumentException("사용 제한 사유가 비어 있습니다");
        }
        return BikeSnapshot.Reason.of(
                reason.getReasonType(), reason.getBasisId(), reason.getAppliedSeq(), reason.getActive());
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }
}
