package com.moduta.simulator.application.device;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.domain.device.VirtualLocationRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-SIM-10 상태 보고 보내기(1단계의 도착 뒤 잠금). 도착 시각이 지난 '옮긴 뒤 잠그기'를 이어서 한다(D-SIM-22).
 *
 * <p>단말마다 트랜잭션을 나눠 한 대가 실패해도 나머지는 잠근다. 실패한 단말은 다음 주기에 다시 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LockArrivedBikes {

    private final VirtualLocationRepository locations;
    private final DeviceLocker deviceLocker;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /** 도착해서 잠글 단말을 모두 처리한다. 먼저 온 조작이나 다른 pod가 이미 처리했으면 아무것도 바꾸지 않는다. */
    public void execute() {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        for (String deviceId : locations.findArrivedToLock(now)) {
            try {
                transaction.executeWithoutResult(status -> deviceLocker.lock(deviceId));
            } catch (RuntimeException e) {
                log.error("도착한 가상 자전거를 잠그지 못했습니다. 1분 뒤 다시 합니다. deviceId={}", deviceId, e);
            }
        }
    }
}
