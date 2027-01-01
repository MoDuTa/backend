package com.moduta.settlement.infra.event.consume;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** 받은 내용을 기능에 넘길 값으로 바꾼다. 계약과 다른 값은 다시 해도 같으므로 바로 실패 토픽으로 보낸다(API 명세서 5장). */
final class PayloadReader {

    /** 결제·항목·환불 번호를 저장하는 컬럼의 길이 */
    private static final int MAX_ID_LENGTH = 40;

    private PayloadReader() {}

    /**
     * 봉투와 내용의 지자체가 같은지 확인하고 바꾼다.
     *
     * @param convert 지자체 번호를 받아 값을 만든다
     */
    static <T> T read(EventEnvelope event, @Nullable String payloadTenantId, Function<String, T> convert) {
        try {
            TenantId tenantId = new TenantId(require(payloadTenantId, "tenantId"));
            if (!tenantId.value().equals(event.tenantId())) {
                throw new IllegalArgumentException("봉투와 내용의 지자체가 다릅니다");
            }
            return convert.apply(tenantId.value());
        } catch (IllegalArgumentException e) {
            throw new UnreadableEventException(e.getMessage() + ": " + event.eventId());
        }
    }

    static <T> T require(@Nullable T value, String field) {
        if (value == null) {
            throw new IllegalArgumentException("이벤트에 필요한 값이 없습니다: " + field);
        }
        return value;
    }

    static String requireId(@Nullable String value, String field) {
        String id = require(value, field);
        if (id.isBlank() || id.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException("이벤트의 번호가 비었거나 너무 깁니다: " + field);
        }
        return id;
    }
}
