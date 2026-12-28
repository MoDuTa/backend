package com.moduta.simulator.application.device;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.application.device.dto.PlaceTenantBikesResult;
import com.moduta.simulator.domain.action.ConsoleAction;
import com.moduta.simulator.domain.action.ConsoleActionRepository;
import com.moduta.simulator.domain.action.ConsoleActionType;
import com.moduta.simulator.domain.action.ConsoleTargetType;
import com.moduta.simulator.domain.copy.StationCopyRepository;
import com.moduta.simulator.domain.device.PlacementCandidate;
import com.moduta.simulator.domain.device.PlacementFailure;
import com.moduta.simulator.domain.device.PlacementFailure.Reason;
import com.moduta.simulator.domain.device.StationSpace;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import com.moduta.simulator.domain.device.VirtualLocationRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-02 가상 자전거 놓기 A1. 창고에 있는 자전거를 그 지자체의 운영 대여소에 거치대 수 안에서 고르게 나눈다. */
@Service
@RequiredArgsConstructor
public class PlaceTenantBikes {

    private final StationCopyRepository stations;
    private final VirtualDeviceRepository devices;
    private final VirtualLocationRepository locations;
    private final ConsoleActionRepository actions;
    private final DatabaseTime databaseTime;

    @Transactional
    public PlaceTenantBikesResult execute(String operatorId, String tenantId) {
        // 대여소와 단말을 모두 잡고 센다. 두 요청이 겹쳐도 거치대 수를 넘지 않고, 기다리는 사이 도착한 자전거도 센다
        List<String> stationIds = stations.lockOperating(tenantId);
        List<String> deviceIds = devices.lockInWarehouse(tenantId);
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        List<StationSpace> spaces = stations.findSpaces(stationIds, now);
        List<PlacementCandidate> candidates = devices.findCandidates(deviceIds, true);
        List<String> placeable = candidates.stream()
                .filter(PlacementCandidate::isPlaceable)
                .map(PlacementCandidate::deviceId)
                .toList();
        List<PlacementFailure> failures = candidates.stream()
                .filter(candidate -> !candidate.isPlaceable())
                .map(candidate -> new PlacementFailure(candidate.bikeNo(), Reason.OPEN_OR_IN_SESSION))
                .toList();
        Map<String, String> assigned = StationSpace.distribute(spaces, placeable);
        int placed = locations.placeFromWarehouse(assigned, now);
        PlaceTenantBikesResult result = PlaceTenantBikesResult.builder()
                .placedCount(placed)
                .stationCount(new HashSet<>(assigned.values()).size())
                .remainingCount(placeable.size() - placed)
                .failures(failures)
                .build();
        actions.insertAll(List.of(new ConsoleAction(
                operatorId,
                ConsoleActionType.PLACE_BULK,
                ConsoleTargetType.TENANT,
                tenantId,
                null,
                Map.of(
                        "placedCount", result.getPlacedCount(),
                        "stationCount", result.getStationCount(),
                        "remainingCount", result.getRemainingCount(),
                        "failureCount", failures.size()),
                now)));
        return result;
    }
}
