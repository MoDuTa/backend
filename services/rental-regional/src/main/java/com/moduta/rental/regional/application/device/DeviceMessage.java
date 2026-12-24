package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.SignedValue;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 단말 서명을 확인한 메시지. 사건의 서명은 아직 확인하지 않았다.
 *
 * @param isCurrentKey 현재 키로 서명했는지. 이전 키로 온 메시지는 사건만 처리한다(D-RNT-186)
 * @param receivedAt 받은 시각(DB 시각)
 */
record DeviceMessage(
        String bikeNo,
        DeviceKey key,
        boolean isCurrentKey,
        SignedValue body,
        List<SignedValue> events,
        OffsetDateTime receivedAt) {}
