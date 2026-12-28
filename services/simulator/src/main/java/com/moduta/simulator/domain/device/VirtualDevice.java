package com.moduta.simulator.domain.device;

import java.time.Duration;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 식별번호가 연결된 가상 단말의 지금 상태(ERD 3.1). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class VirtualDevice {

    private final String deviceId;
    private final byte[] publicKey;
    private final byte[] privateKeyEnc;
    private final String encKeyId;
    private final String bikeNo;
    private final String tenantId;
    private final LockState lockState;
    private final long bootNo;
    private final OffsetDateTime bootedAt;
    private final long lastEventSeq;

    /** 부팅한 뒤 지난 밀리초. 단말은 벽시계가 없어 시각 대신 이 값을 담는다. */
    public long elapsedMsAt(OffsetDateTime time) {
        return Math.max(0, Duration.between(bootedAt, time).toMillis());
    }
}
