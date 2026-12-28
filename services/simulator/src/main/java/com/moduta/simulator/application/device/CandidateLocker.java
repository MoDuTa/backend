package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.device.CandidateIds;
import com.moduta.simulator.domain.device.CandidateIds.Candidate;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 후보 번호로 가상 단말을 찾아 잠근다. F-SIM-07·08·09가 함께 쓰며, 부르는 쪽의 트랜잭션 안에서 부른다. */
@Component
@RequiredArgsConstructor
class CandidateLocker {

    private final CandidateIds candidateIds;
    private final VirtualDeviceRepository devices;
    private final AnomalySettingRepository anomalySettings;
    private final DeviceLocker deviceLocker;

    /**
     * 답하지 않을 후보면 null이다. 없는 후보, 식별번호를 뗀 단말(R-SIM-01), BLE 응답 없음 재현, 재현이 꺼진 가짜 후보가 여기에 든다.
     *
     * <p>이미 도착한 단말이면 예약한 잠금을 먼저 한다(D-SIM-41). 가짜 후보에 온 요청은 진짜 단말의 상태를 바꾸지 않는다(D-SIM-40).
     */
    @Nullable
    LockedCandidate lock(String candidateId) {
        Candidate candidate = candidateIds.decode(candidateId);
        if (candidate == null) {
            return null;
        }
        VirtualDevice device = devices.lockLinked(candidate.deviceId());
        if (device == null) {
            return null;
        }
        Set<AnomalyType> anomalies = anomalySettings.findDeviceAnomalies(device.getDeviceId());
        if (anomalies.contains(AnomalyType.BLE_NO_RESPONSE)
                || (candidate.isFake() && !anomalies.contains(AnomalyType.FAKE_CANDIDATE))) {
            return null;
        }
        LockedCandidate locked = new LockedCandidate(device, candidate.isFake(), anomalies);
        return locked.isFake() ? locked : deviceLocker.settle(locked).locked();
    }
}
