package com.moduta.rental.regional.application.copy;

import com.moduta.rental.regional.application.port.StationPort;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * F-RNT-26 사본 갱신·대조(1단계, 대여소). 이벤트가 다른 대여소로 옮긴 비콘이 지금 어디에 설치돼 있는지 원본에 물어 맞춘다(D-RNT-180).
 *
 * <p>두 대여소의 버전은 서로 비교할 수 없어, 옛 대여소의 앞선 변경이 늦게 온 것인지 이벤트만으로는 알 수 없다. 이벤트를 반영한 트랜잭션이 끝난 뒤에 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConfirmMovedBeacons {

    private final StationPort stationPort;
    private final ApplyStationChange applyStationChange;

    /** 원본이 응답하지 않으면 이벤트대로 둔다. 틀렸으면 {@link SyncBlockedCopy}가 막힌 판정 뒤에 맞춘다. */
    public void execute(List<String> beaconIds) {
        for (String beaconId : beaconIds) {
            try {
                stationPort.findByBeacon(beaconId).forEach(station -> applyStationChange.execute(station, true));
            } catch (RuntimeException e) {
                log.warn("옮긴 비콘의 지금 대여소를 확인하지 못해 이벤트대로 둡니다: {}", beaconId, e);
            }
        }
    }
}
