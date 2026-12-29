package com.moduta.rental.central.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import org.jspecify.annotations.Nullable;

/** 받은 내용의 필수값을 확인한다. 계약과 다른 값은 다시 해도 같으므로 바로 실패 토픽으로 보낸다. */
record PayloadFields(EventEnvelope event) {

    /** 비어 있으면 안 되는 값 */
    <T> T require(@Nullable T value, String field) {
        if (value == null || (value instanceof String text && text.isBlank())) {
            throw new UnreadableEventException(
                    "%s 필수값이 없습니다: %s %s".formatted(event.eventType(), field, event.eventId()));
        }
        return value;
    }

    /** {@code min} 이상이어야 하는 값 */
    int requireAtLeast(@Nullable Integer value, int min, String field) {
        int number = require(value, field);
        if (number < min) {
            throw new UnreadableEventException(
                    "%s 값이 잘못됐습니다: %s=%d %s".formatted(event.eventType(), field, number, event.eventId()));
        }
        return number;
    }

    /**
     * 이 번호의 대여가 속한 지자체. 번호 앞자리와 봉투의 지자체가 같아야 한다.
     *
     * @param rideId 대여 번호나 이력 번호. 앞 3자리가 지자체 번호다
     */
    String requireTenantOf(String rideId) {
        String tenantId = require(event.tenantId(), "tenantId");
        if (!rideId.startsWith(tenantId + "-")) {
            throw new UnreadableEventException(
                    "%s 봉투와 번호의 지자체가 다릅니다: %s".formatted(event.eventType(), event.eventId()));
        }
        return tenantId;
    }
}
