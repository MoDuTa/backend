package com.moduta.simulator.domain.device;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 가상 단말이 지금 있는 곳과 최근 인식 비콘(ERD 3.2). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class VirtualLocation {

    private final LocationType locationType;
    /** 대여소에 있을 때만 */
    private final @Nullable String stationId;
    /** 창고이거나, 창고에서 좌표 없이 나와 좌표를 모르면 false */
    @Getter(AccessLevel.NONE)
    private final boolean hasPoint;

    private final @Nullable OffsetDateTime moveStartedAt;
    private final @Nullable OffsetDateTime moveArriveAt;
    private final boolean isLockOnArrival;
    private final @Nullable OffsetDateTime stoppedAt;
    /** 멈춘 뒤 마지막으로 인식한 비콘. 지금은 꺼졌거나 철거됐을 수 있다. */
    private final BeaconSighting recentBeacons;

    public boolean hasPoint() {
        return hasPoint;
    }

    public boolean isMoving() {
        return locationType == LocationType.MOVING;
    }

    /** 도착 시각이 됐지만 아직 도착 위치로 바꾸지 않았는지 */
    public boolean hasArrivedAt(OffsetDateTime time) {
        return moveArriveAt != null && !moveArriveAt.isAfter(time);
    }

    /** 지금 위치나 지금 이동이 시작된 시각. 창고면 null이다. */
    public @Nullable OffsetDateTime since() {
        return isMoving() ? moveStartedAt : stoppedAt;
    }
}
