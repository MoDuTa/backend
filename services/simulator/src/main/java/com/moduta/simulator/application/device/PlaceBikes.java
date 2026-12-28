package com.moduta.simulator.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.application.device.dto.PlaceBikesCommand;
import com.moduta.simulator.application.device.dto.PlaceBikesResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.action.ConsoleAction;
import com.moduta.simulator.domain.action.ConsoleActionRepository;
import com.moduta.simulator.domain.action.ConsoleActionType;
import com.moduta.simulator.domain.action.ConsoleTargetType;
import com.moduta.simulator.domain.copy.StationCopyRepository;
import com.moduta.simulator.domain.device.PlaceType;
import com.moduta.simulator.domain.device.PlacementCandidate;
import com.moduta.simulator.domain.device.PlacementFailure;
import com.moduta.simulator.domain.device.PlacementFailure.Reason;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import com.moduta.simulator.domain.device.VirtualLocationRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-02 가상 자전거 놓기. 잠겨 있고 세션이 없는 자전거만 놓고, 놓지 못한 것은 이유와 함께 답한다. */
@Service
@RequiredArgsConstructor
public class PlaceBikes {

    private final StationCopyRepository stations;
    private final VirtualDeviceRepository devices;
    private final VirtualLocationRepository locations;
    private final ConsoleActionRepository actions;
    private final DatabaseTime databaseTime;

    @Transactional
    public PlaceBikesResult execute(PlaceBikesCommand command) {
        checkPlace(command);
        @Nullable String stationId = command.getStationId();
        // 대여소를 단말보다 먼저 잡는다. 일괄 놓기와 순서가 같아야 서로 기다리지 않는다
        if (stationId != null && stations.lockForPlacement(List.of(stationId)).isEmpty()) {
            throw new BusinessException(SimulatorErrorCode.SIM_STATION_NOT_FOUND);
        }
        Set<String> bikeNos = new LinkedHashSet<>(command.getBikeNos());
        Map<String, PlacementCandidate> candidates =
                devices.findCandidates(devices.lockByBikeNos(bikeNos), false).stream()
                        .collect(Collectors.toMap(PlacementCandidate::bikeNo, Function.identity()));
        List<PlacementCandidate> placed = new ArrayList<>();
        List<PlacementFailure> failures = new ArrayList<>();
        for (String bikeNo : bikeNos) {
            PlacementCandidate candidate = candidates.get(bikeNo);
            if (candidate == null) {
                failures.add(new PlacementFailure(bikeNo, Reason.NOT_LINKED));
            } else if (!candidate.isPlaceable()) {
                failures.add(new PlacementFailure(bikeNo, Reason.OPEN_OR_IN_SESSION));
            } else {
                placed.add(candidate);
            }
        }
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        locations.place(
                placed.stream().map(PlacementCandidate::deviceId).toList(),
                command.getPlaceType().getLocationType(),
                stationId,
                command.getLatitude(),
                command.getLongitude(),
                now);
        Map<String, Object> detail = detail(command);
        actions.insertAll(placed.stream()
                .map(device -> new ConsoleAction(
                        command.getOperatorId(),
                        ConsoleActionType.PLACE,
                        ConsoleTargetType.DEVICE,
                        device.deviceId(),
                        device.bikeNo(),
                        detail,
                        now))
                .toList());
        return PlaceBikesResult.builder()
                .placedCount(placed.size())
                .failures(failures)
                .build();
    }

    /** 놓을 곳에 맞지 않는 값이 함께 오면 잘못 고른 것일 수 있어 놓지 않는다. */
    private static void checkPlace(PlaceBikesCommand command) {
        boolean hasLatitude = command.getLatitude() != null;
        boolean hasLongitude = command.getLongitude() != null;
        boolean isStation = command.getPlaceType() == PlaceType.STATION;
        if (isStation != (command.getStationId() != null)
                || hasLatitude != hasLongitude
                || (hasLatitude && command.getPlaceType() != PlaceType.CENTER)) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
    }

    private static Map<String, Object> detail(PlaceBikesCommand command) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("placeType", command.getPlaceType().name());
        if (command.getStationId() != null) {
            detail.put("stationId", command.getStationId());
        }
        if (command.getLatitude() != null && command.getLongitude() != null) {
            detail.put("latitude", command.getLatitude());
            detail.put("longitude", command.getLongitude());
        }
        return detail;
    }
}
