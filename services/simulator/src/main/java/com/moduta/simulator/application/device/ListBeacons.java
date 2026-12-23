package com.moduta.simulator.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.simulator.application.device.dto.BeaconResult;
import com.moduta.simulator.application.device.dto.ListBeaconsCommand;
import com.moduta.simulator.application.device.mapper.DeviceResultMapper;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.anomaly.AnomalySetting;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyTargetType;
import com.moduta.simulator.domain.copy.BeaconStatus;
import com.moduta.simulator.domain.copy.VirtualBeaconRepository;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-05 시뮬레이터 상태 조회(가상 비콘). 철거된 비콘도 고정 비콘 식별번호 순서로 답한다. */
@Service
@RequiredArgsConstructor
public class ListBeacons {

    private final VirtualBeaconRepository beacons;
    private final AnomalySettingRepository anomalies;
    private final CursorCodec cursors;
    private final DeviceResultMapper mapper;

    /** 다음 쪽 키는 이미 커서로 바꾼 값이다. */
    @Transactional(readOnly = true)
    public PageSlice<BeaconResult, String> execute(ListBeaconsCommand command) {
        @Nullable String tenantId = command.getTenantId();
        @Nullable String stationId = command.getStationId();
        if (tenantId == null && stationId == null) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
        @Nullable Object[] conditions = {"API-SIM-08", tenantId, stationId};
        @Nullable String after = cursors.decode(command.getCursor(), String.class, conditions);
        PageSlice<BeaconStatus, String> page = PageSlice.of(
                beacons.findStatuses(tenantId, stationId, after, command.getSize() + 1),
                command.getSize(),
                BeaconStatus::beaconId);
        Map<String, List<AnomalySetting>> byBeacon = anomalies
                .findByTargetTypeAndTargetIdInOrderByTurnedOnAtAscAnomalyTypeAsc(
                        AnomalyTargetType.BEACON,
                        page.items().stream().map(BeaconStatus::beaconId).toList())
                .stream()
                .collect(Collectors.groupingBy(AnomalySetting::getTargetId));
        return new PageSlice<>(
                page.items().stream()
                        .map(beacon -> mapper.toResult(beacon, byBeacon.getOrDefault(beacon.beaconId(), List.of())))
                        .toList(),
                cursors.encode(page.nextKey(), conditions),
                page.size());
    }
}
