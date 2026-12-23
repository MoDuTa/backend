package com.moduta.rental.regional.infra.client.bike;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.response.PageResponse;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.VersionPage;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import com.moduta.rental.regional.infra.client.bike.dto.BikeSnapshotClientResponse;
import com.moduta.rental.regional.infra.client.bike.dto.BikeVersionClientResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 같은 지역 bike의 사본 대조용 조회(API-BIK-16·17). 다른 지자체의 자전거가 섞여 오면 받지 않는다. */
@Component
@RequiredArgsConstructor
class BikeClientAdapter implements BikePort {

    private final BikeClient client;
    private final DeploymentNames names;

    @Override
    public VersionPage listVersions(@Nullable String cursor) {
        PageResponse<BikeVersionClientResponse> response = client.listVersions(cursor);
        Map<String, Long> versions = new LinkedHashMap<>();
        for (BikeVersionClientResponse row : response.data()) {
            @Nullable Long version = row.getBikeVersion();
            String bikeNo = BikeSnapshot.requireVersioned(tenantId(), row.getBikeNo(), version);
            versions.put(bikeNo, version == null ? 0 : version);
        }
        return new VersionPage(versions, response.page().nextCursor());
    }

    @Override
    public List<BikeSnapshot> getSnapshots(List<String> bikeNos) {
        return client.getSnapshots(String.join(",", bikeNos)).data().stream()
                .map(this::toSnapshot)
                .toList();
    }

    private BikeSnapshot toSnapshot(BikeSnapshotClientResponse row) {
        if (!tenantId().equals(row.getTenantId())) {
            throw new IllegalArgumentException("다른 지자체의 자전거가 왔습니다: " + row.getBikeNo());
        }
        @Nullable List<BikeSnapshotClientResponse.Reason> reasons = row.getReasons();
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
                        : reasons.stream()
                                .map(reason -> BikeSnapshot.Reason.of(
                                        reason.getReasonType(),
                                        reason.getBasisId(),
                                        reason.getAppliedSeq(),
                                        reason.getActive()))
                                .toList());
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }
}
