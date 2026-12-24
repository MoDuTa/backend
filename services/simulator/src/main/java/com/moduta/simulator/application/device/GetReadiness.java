package com.moduta.simulator.application.device;

import com.moduta.common.core.deployment.ModutaProperties;
import com.moduta.simulator.application.device.dto.GetReadinessResult;
import com.moduta.simulator.application.device.dto.ServerKeyResult;
import com.moduta.simulator.application.device.mapper.DeviceResultMapper;
import com.moduta.simulator.domain.anomaly.AnomalySetting;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyTargetType;
import com.moduta.simulator.domain.copy.CopySyncRepository;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import com.moduta.simulator.domain.serverkey.ServerKeyRepository;
import com.moduta.simulator.domain.serverkey.ServerKeyStatus;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-05 시뮬레이터 상태 조회(준비 상태). 연결 대기 수, 지자체별 단말 공통 설정, 사본 대조 기록을 답한다. */
@Service
@RequiredArgsConstructor
public class GetReadiness {

    private final VirtualDeviceRepository devices;
    private final ServerKeyRepository serverKeys;
    private final AnomalySettingRepository anomalies;
    private final CopySyncRepository syncs;
    private final DeviceResultMapper mapper;
    private final ModutaProperties deployment;

    @Transactional(readOnly = true)
    public GetReadinessResult execute() {
        return GetReadinessResult.builder()
                .waitingDeviceCount(devices.countWaiting())
                .waitingPendingEventCount(devices.countWaitingPendingEvents())
                .linkedDeviceCount(devices.countLinked())
                .serverKeys(findServerKeys())
                .pgAnomalies(
                        mapper.toAnomalies(anomalies.findByTargetTypeAndTargetIdInOrderByTurnedOnAtAscAnomalyTypeAsc(
                                AnomalyTargetType.PG, List.of(AnomalySetting.PG_TARGET_ID))))
                .copySyncs(mapper.toCopySyncs(syncs.findAll()))
                .build();
    }

    /** 배포 설정의 지자체와 키가 저장된 지자체를 합친다. 키를 빠뜨린 지자체와 잘못 넣은 번호가 함께 드러난다(D-SIM-29). */
    private List<ServerKeyResult> findServerKeys() {
        Map<String, ServerKeyStatus> byTenant = new TreeMap<>();
        for (String tenantId : deployment.tenants()) {
            byTenant.put(tenantId, new ServerKeyStatus(tenantId, List.of(), false));
        }
        serverKeys.findAll().forEach(status -> byTenant.put(status.tenantId(), status));
        Set<String> configured = new HashSet<>(deployment.tenants());
        return byTenant.values().stream()
                .map(status -> mapper.toResult(status, configured.contains(status.tenantId())))
                .toList();
    }
}
