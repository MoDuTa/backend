package com.moduta.simulator.application.device;

import com.moduta.simulator.application.device.dto.CandidateResult;
import com.moduta.simulator.config.BleProperties;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.device.CandidateIds;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-06 근처 단말 찾기. 앱의 BLE 광고 검색을 대신한다. 앱 사용자의 위치는 보지 않고, 가상 단말의 상태도 바꾸지 않는다. */
@Service
@RequiredArgsConstructor
public class FindCandidates {

    private final VirtualDeviceRepository devices;
    private final AnomalySettingRepository anomalySettings;
    private final CandidateIds candidateIds;
    private final BleProperties ble;

    /** 연결된 가상 단말이 없으면 빈 목록이다(E1). 가짜 후보 재현이면 가짜가 앞에 온다. */
    @Transactional(readOnly = true)
    public List<CandidateResult> execute(String bikeNo) {
        String deviceId = devices.findIdByBikeNo(bikeNo);
        if (deviceId == null) {
            return List.of();
        }
        return anomalySettings.findDeviceAnomalies(deviceId).contains(AnomalyType.FAKE_CANDIDATE)
                ? List.of(candidate(deviceId, true, 1), candidate(deviceId, false, 2))
                : List.of(candidate(deviceId, false, 1));
    }

    private CandidateResult candidate(String deviceId, boolean isFake, int order) {
        return CandidateResult.builder()
                .candidateId(candidateIds.encode(deviceId, isFake))
                .rssi(ble.rssi())
                .order(order)
                .build();
    }
}
