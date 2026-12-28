package com.moduta.simulator.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.simulator.application.device.dto.DeviceResult;
import com.moduta.simulator.application.device.dto.ListDevicesCommand;
import com.moduta.simulator.application.device.mapper.DeviceResultMapper;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.anomaly.AnomalySetting;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyTargetType;
import com.moduta.simulator.domain.device.DeviceStatus;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-05 시뮬레이터 상태 조회(가상 단말). 식별번호가 연결된 것만 자전거 식별번호 순서로 답한다. */
@Service
@RequiredArgsConstructor
public class ListDevices {

    private final VirtualDeviceRepository devices;
    private final AnomalySettingRepository anomalies;
    private final CursorCodec cursors;
    private final DeviceResultMapper mapper;
    private final DatabaseTime databaseTime;

    /** 다음 쪽 키는 이미 커서로 바꾼 값이다. */
    @Transactional(readOnly = true)
    public PageSlice<DeviceResult, String> execute(ListDevicesCommand command) {
        @Nullable String tenantId = command.getTenantId();
        @Nullable String bikeNo = command.getBikeNo();
        @Nullable String stationId = command.getStationId();
        if (tenantId == null && bikeNo == null && stationId == null) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
        @Nullable Object[] conditions = {"API-SIM-07", tenantId, bikeNo, stationId};
        @Nullable String after = cursors.decode(command.getCursor(), String.class, conditions);
        PageSlice<DeviceStatus, String> page = PageSlice.of(
                devices.findStatuses(
                        tenantId,
                        bikeNo,
                        stationId,
                        after,
                        command.getSize() + 1,
                        databaseTime.now().atOffset(ZoneOffset.UTC)),
                command.getSize(),
                DeviceStatus::bikeNo);
        Map<String, List<AnomalySetting>> byDevice = anomalies
                .findByTargetTypeAndTargetIdInOrderByTurnedOnAtAscAnomalyTypeAsc(
                        AnomalyTargetType.DEVICE,
                        page.items().stream().map(DeviceStatus::deviceId).toList())
                .stream()
                .collect(Collectors.groupingBy(AnomalySetting::getTargetId));
        return new PageSlice<>(
                page.items().stream()
                        .map(device -> mapper.toResult(device, byDevice.getOrDefault(device.deviceId(), List.of())))
                        .toList(),
                cursors.encode(page.nextKey(), conditions),
                page.size());
    }
}
