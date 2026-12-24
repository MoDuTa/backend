package com.moduta.simulator.infra.client.bike;

import com.moduta.common.core.response.PageResponse;
import com.moduta.simulator.application.port.BikePort;
import com.moduta.simulator.application.port.VersionPage;
import com.moduta.simulator.domain.copy.BikeSnapshot;
import com.moduta.simulator.infra.client.bike.dto.BikeVersionClientResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 지역 bike의 사본 대조용 조회(API-BIK-16·17). 다른 지자체의 자전거가 섞여 오면 받지 않는다. */
@Component
@RequiredArgsConstructor
class BikeClientAdapter implements BikePort {

    private final BikeClient client;

    @Override
    public VersionPage listVersions(String tenantId, @Nullable String cursor) {
        PageResponse<BikeVersionClientResponse> response = client.listVersions(tenantId, cursor);
        Map<String, Long> versions = new LinkedHashMap<>();
        for (BikeVersionClientResponse row : response.data()) {
            // 번호, 소속, 버전의 형식을 이벤트와 같은 기준으로 확인한다
            BikeSnapshot checked = BikeSnapshot.of(row.getBikeNo(), tenantId, null, row.getBikeVersion());
            versions.put(checked.bikeNo(), checked.version());
        }
        return new VersionPage(versions, response.page().nextCursor());
    }

    @Override
    public List<BikeSnapshot> getSnapshots(String tenantId, List<String> bikeNos) {
        return client.getSnapshots(tenantId, String.join(",", bikeNos)).data().stream()
                .map(row -> {
                    if (!tenantId.equals(row.getTenantId())) {
                        throw new IllegalArgumentException("다른 지자체의 자전거가 왔습니다: " + row.getBikeNo());
                    }
                    return BikeSnapshot.of(
                            row.getBikeNo(), row.getTenantId(), row.getCurrentPublicKey(), row.getBikeVersion());
                })
                .toList();
    }
}
