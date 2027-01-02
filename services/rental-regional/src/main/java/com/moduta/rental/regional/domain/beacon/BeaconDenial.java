package com.moduta.rental.regional.domain.beacon;

import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.lock.DenyReason;
import java.time.OffsetDateTime;

/**
 * 비콘이 없거나 확인할 수 없어 반납하지 못한 잠금(ERD 3.9).
 *
 * @param reason {@code NO_BEACON}이나 {@code BEACON_UNKNOWN}
 * @param center 잠근 곳의 가운데 위치. 이런 잠금은 비콘으로 대여소를 알 수 없어 위치로 정한다
 */
public record BeaconDenial(
        long judgementId, String bikeNo, DenyReason reason, Position center, OffsetDateTime judgedAt) {}
