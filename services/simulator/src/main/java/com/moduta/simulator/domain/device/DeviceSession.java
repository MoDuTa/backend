package com.moduta.simulator.domain.device;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 가상 단말이 지금 들고 있는 대여 세션(ERD 3.3). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class DeviceSession {

    private final String deviceId;
    private final String rentalId;
    /** 이 세션을 만든 허가값의 요청 번호. 세션 종료 증거에 담는다(D-SIM-28). */
    private final String requestId;
    /** 재부팅으로 버렸으면 null */
    private final byte @Nullable [] sessionKeyEnc;

    private final int validSeconds;
    private final OffsetDateTime receivedAt;
    private final OffsetDateTime expiresAt;
}
