package com.moduta.rental.regional.domain.bike;

import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.DeviceTime;
import com.moduta.rental.regional.domain.device.Position;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 상태 보고로 알게 된 자전거의 마지막 값(ERD 3.12).
 *
 * @param deviceKey 보고를 보낸 단말
 * @param reportedAt 보고를 보낸 때. 같은 단말의 보고끼리 순서를 가린다
 * @param position 위치. 이번 보고로 알 수 없으면 null이고, 앞서 저장한 위치를 그대로 둔다
 * @param beaconId 인식한 자기 지자체 비콘. {@code beaconSeenAt}과 함께만 있다
 * @param otherTenantId 다른 지자체 비콘의 지자체 번호. {@code otherBeaconId}와 함께만 있다
 */
public record BikeSeen(
        String bikeNo,
        DeviceKey deviceKey,
        DeviceTime reportedAt,
        @Nullable Position position,
        @Nullable String beaconId,
        @Nullable OffsetDateTime beaconSeenAt,
        @Nullable String otherTenantId,
        @Nullable String otherBeaconId,
        boolean isLocked,
        int batteryPercent) {}
