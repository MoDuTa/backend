package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.device.VirtualDevice;
import java.util.Set;

/**
 * 잠근 가상 단말과 켜진 이상 재현. 앱의 요청이면 앱이 고른 후보다.
 *
 * @param isFake 앱이 고른 것이 가짜 후보인지. 진짜 가상 단말의 상태를 바꾸지 않는다(D-SIM-40)
 * @param anomalies 이 단말에 켜진 이상 재현
 */
record LockedCandidate(VirtualDevice device, boolean isFake, Set<AnomalyType> anomalies) {

    boolean has(AnomalyType anomaly) {
        return anomalies.contains(anomaly);
    }

    /** 단말 응답과 사건을 다른 키로 서명하는지(R-SIM-06). 단말 메시지와 봉인된 사건 기록, 미실행 증명은 원래 키로 한다(D-SIM-25). */
    boolean signsWithOtherKey() {
        return isFake || has(AnomalyType.SIGNATURE_MISMATCH);
    }
}
