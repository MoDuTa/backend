package com.moduta.prediction.infra.client.integration;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.prediction.application.port.StationNumberPort;
import com.moduta.prediction.domain.copy.LocalIds;
import com.moduta.prediction.infra.client.integration.dto.StationNumbersClientResponse;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 같은 지역 integration의 대여소 공개 자료 번호 조회(API-ITG-11). */
@Component
@RequiredArgsConstructor
class IntegrationClientAdapter implements StationNumberPort {

    private final IntegrationClient client;
    private final DeploymentNames names;

    @Override
    public Map<String, String> getNumbers() {
        StationNumbersClientResponse response = client.getStationNumbers().data();
        if (response == null || response.stations() == null) {
            throw new IllegalStateException("integration이 준 대여소 번호 목록이 비었습니다");
        }
        String tenantId = names.tenantId().orElseThrow().value();
        Map<String, String> numbers = new HashMap<>();
        Set<String> stationIds = new HashSet<>();
        for (StationNumbersClientResponse.@Nullable Station station : response.stations()) {
            if (station == null) {
                throw new IllegalStateException("integration이 준 대여소 번호 목록에 빈 줄이 있습니다");
            }
            String stationId = LocalIds.requireIssuedStation(tenantId, station.stationId());
            if (!stationIds.add(stationId)) {
                throw new IllegalStateException("integration이 같은 대여소를 두 번 줬습니다: " + stationId);
            }
            String stationNo = station.stationNo();
            if (stationNo != null && !stationNo.isBlank()) {
                numbers.put(stationId, stationNo);
            }
        }
        return numbers;
    }
}
