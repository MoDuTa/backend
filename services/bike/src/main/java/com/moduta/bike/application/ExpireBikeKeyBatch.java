package com.moduta.bike.application;

import com.moduta.bike.domain.DeviceBindings;
import com.moduta.common.persistence.DatabaseTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** F-BIK-03 한 자전거의 만료 처리가 롤백돼도 나머지 대상은 계속 처리한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExpireBikeKeyBatch {
    private final DeviceBindings bindings;
    private final DatabaseTime databaseTime;
    private final ExpireBikeKeys expire;

    public void execute() {
        var now = databaseTime.now().atOffset(ZoneOffset.ofHours(9));
        for (var bikeNo : bindings.expiredBikes(now)) {
            try {
                expire.execute(bikeNo);
            } catch (RuntimeException ex) {
                log.warn(
                        "자전거 {} 단말 키 만료 처리 실패. 다음 회차에 재시도합니다. 오류 유형 {}",
                        bikeNo,
                        ex.getClass().getSimpleName());
            }
        }
    }
}
