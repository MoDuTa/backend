package com.moduta.simulator.application.device.mapper;

import com.moduta.simulator.application.device.dto.ActiveAnomalyResult;
import com.moduta.simulator.application.device.dto.AnomalyResult;
import com.moduta.simulator.application.device.dto.BeaconResult;
import com.moduta.simulator.application.device.dto.ConsoleActionResult;
import com.moduta.simulator.application.device.dto.CopySyncResult;
import com.moduta.simulator.application.device.dto.DeviceResult;
import com.moduta.simulator.application.device.dto.ServerKeyResult;
import com.moduta.simulator.domain.action.StoredConsoleAction;
import com.moduta.simulator.domain.anomaly.AnomalySetting;
import com.moduta.simulator.domain.copy.BeaconStatus;
import com.moduta.simulator.domain.copy.CopySync;
import com.moduta.simulator.domain.device.DeviceStatus;
import com.moduta.simulator.domain.serverkey.ServerKeyStatus;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** F-SIM-01·04·05 가상 단말, 비콘, 준비 상태, 조작 기록을 결과로 바꾼다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface DeviceResultMapper {

    DeviceResult toResult(DeviceStatus device, List<AnomalySetting> anomalies);

    BeaconResult toResult(BeaconStatus beacon, List<AnomalySetting> anomalies);

    ServerKeyResult toResult(ServerKeyStatus status, boolean isConfigured);

    ConsoleActionResult toResult(StoredConsoleAction action);

    AnomalyResult toResult(AnomalySetting anomaly);

    List<AnomalyResult> toAnomalies(List<AnomalySetting> anomalies);

    List<ActiveAnomalyResult> toActiveAnomalies(List<AnomalySetting> anomalies);

    List<CopySyncResult> toCopySyncs(List<CopySync> syncs);
}
