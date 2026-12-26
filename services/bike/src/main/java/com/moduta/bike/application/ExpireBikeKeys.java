package com.moduta.bike.application;

import com.moduta.bike.domain.BikeWriteRepository;
import com.moduta.bike.domain.DeviceBindings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIK-03 일반 교체 이전 키와 사고 보류 지문 만료. */
@Service
@RequiredArgsConstructor
public class ExpireBikeKeys {
    private final DeviceBindings bindings;
    private final DeviceChanges changes;
    private final BikeWriteRepository bikes;

    @Transactional
    public void execute(String bikeNo) {
        var bike = bikes.lock(bikeNo);
        if (bike.isEmpty()) return;
        var now = changes.now();
        if (bindings.expire(bike.get().bikeId(), now)) changes.changed(bikeNo, now);
    }
}
