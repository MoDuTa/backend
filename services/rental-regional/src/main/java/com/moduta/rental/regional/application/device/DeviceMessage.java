package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.SignedValue;
import java.time.OffsetDateTime;
import java.util.List;

/** 단말 서명을 확인한 LTE 메시지. 사건의 서명은 아직 확인하지 않았다. */
record DeviceMessage(DeviceSource source, SignedValue body, List<SignedValue> events) {

    String bikeNo() {
        return source.bikeNo();
    }

    DeviceKey key() {
        return source.key();
    }

    OffsetDateTime receivedAt() {
        return source.receivedAt();
    }
}
