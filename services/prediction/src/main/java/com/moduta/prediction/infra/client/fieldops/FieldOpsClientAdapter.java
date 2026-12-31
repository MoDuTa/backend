package com.moduta.prediction.infra.client.fieldops;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.prediction.application.port.FieldOpsPort;
import com.moduta.prediction.domain.ops.OpsCenterReport;
import com.moduta.prediction.infra.client.fieldops.dto.OperationStatusClientResponse;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 같은 지역 field-ops의 운행 현황 조회(API-FOP-40). 센터마다의 값은 받는 쪽이 확인한다. */
@Component
@RequiredArgsConstructor
class FieldOpsClientAdapter implements FieldOpsPort {

    private final FieldOpsClient client;
    private final DeploymentNames names;

    @Override
    public List<@Nullable OpsCenterReport> getCenters() {
        OperationStatusClientResponse response = client.getOperationStatus().data();
        String tenantId = names.tenantId().orElseThrow().value();
        if (response == null || !tenantId.equals(response.getTenantId()) || response.getCenters() == null) {
            throw new IllegalStateException("field-ops가 준 운행 현황이 이 지자체의 것이 아니거나 비었습니다");
        }
        List<@Nullable OpsCenterReport> centers = new ArrayList<>();
        for (OperationStatusClientResponse.@Nullable Center center : response.getCenters()) {
            centers.add(center == null ? null : toReport(center));
        }
        return centers;
    }

    private static OpsCenterReport toReport(OperationStatusClientResponse.Center center) {
        return new OpsCenterReport(
                center.getCenterId(),
                center.getStatusAt(),
                center.getPlanVersion(),
                center.getWorkingTruckCount(),
                center.getManualRecoveryTruckCount(),
                center.getNormalLoad(),
                center.getBrokenLoad(),
                center.getFreeCapacity(),
                toStations(center.getStations()));
    }

    private static @Nullable List<OpsCenterReport.@Nullable Station> toStations(
            @Nullable List<OperationStatusClientResponse.@Nullable Station> stations) {
        if (stations == null) {
            return null;
        }
        List<OpsCenterReport.@Nullable Station> rows = new ArrayList<>();
        for (OperationStatusClientResponse.@Nullable Station station : stations) {
            rows.add(
                    station == null
                            ? null
                            : new OpsCenterReport.Station(
                                    station.getStationId(),
                                    station.getRemainingDeployQty(),
                                    station.getRemainingCollectQty(),
                                    station.getIsWorking(),
                                    station.getIsArrivalProtected(),
                                    station.getNextEtaAt()));
        }
        return rows;
    }
}
