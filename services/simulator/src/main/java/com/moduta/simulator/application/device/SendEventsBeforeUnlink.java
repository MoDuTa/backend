package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.copy.BikeSnapshot;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-SIM-11 자산 사본 반영(E3). 식별번호를 떼면 사건을 보낼 수 없으므로 떼기 전에 남은 사건을 한 번 더 보낸다.
 *
 * <p>rental의 응답을 기다리는 동안 트랜잭션을 잡지 않도록 {@link ApplyBikeChange}보다 먼저, 트랜잭션 밖에서 부른다. 보내지 못해도 연결은 바꾼다. 남은
 * 사건은 콘솔에 보인다. 연결 대기면 준비 상태(API-SIM-09), 다른 자전거에 이어졌으면 가상 단말 조회(API-SIM-07)다.
 *
 * <p>예약한 잠금을 하지 못하면 남은 사건도 없어 잠금 결과를 잃는다. 그때는 {@link ApplyBikeChange}가 식별번호를 떼지 않고 되돌린다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SendEventsBeforeUnlink {

    private final VirtualDeviceRepository devices;
    private final DeviceLocker deviceLocker;
    private final SendEvents sendEvents;
    private final TransactionTemplate transaction;

    public void execute(BikeSnapshot bike) {
        for (String deviceId : devices.findUnlinking(bike.bikeNo(), bike.keyFingerprint(), bike.version())) {
            try {
                // 식별번호를 떼면 예약도 지워진다. 이미 도착했으면 예약한 잠금을 먼저 한다
                transaction.executeWithoutResult(status -> deviceLocker.lock(deviceId));
            } catch (RuntimeException e) {
                log.warn("식별번호를 떼기 전에 예약한 잠금을 하지 못했습니다. deviceId={}", deviceId, e);
            }
            try {
                String failure = sendEvents.execute(deviceId);
                if (failure != null) {
                    log.warn("식별번호를 떼기 전에 사건을 보내지 못했습니다. deviceId={} 까닭: {}", deviceId, failure);
                }
            } catch (RuntimeException e) {
                log.warn("식별번호를 떼기 전에 사건을 보내지 못했습니다. deviceId={}", deviceId, e);
            }
        }
    }
}
