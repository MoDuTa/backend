package com.moduta.simulator.domain.device;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 서명한 사건 하나(ERD 3.6). 다시 보낼 때도 이 바이트를 그대로 쓴다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class DeviceEvent {

    private final String deviceId;
    private final long eventSeq;
    /** 사건이 생긴 때에 연결된 지자체. 이 지자체의 rental에만 보낸다(D-SIM-43). */
    private final String tenantId;

    private final DeviceEventType eventType;
    private final @Nullable String rentalId;
    private final @Nullable String requestId;
    private final long bootNo;
    private final long elapsedMs;
    private final SignedValue signed;
    private final OffsetDateTime occurredAt;
}
