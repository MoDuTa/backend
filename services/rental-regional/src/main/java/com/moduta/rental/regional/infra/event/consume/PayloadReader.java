package com.moduta.rental.regional.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** 받은 내용을 사본에 쓸 값으로 바꾼다. 계약과 다른 값은 다시 해도 같으므로 바로 실패 토픽으로 보낸다. */
final class PayloadReader {

    private PayloadReader() {}

    /**
     * 봉투와 내용의 지자체가 같은지 확인하고 바꾼다.
     *
     * @param convert 봉투의 지자체 번호를 받아 값을 만든다
     */
    static <T> T read(EventEnvelope event, @Nullable String payloadTenantId, Function<String, T> convert) {
        @Nullable String tenantId = event.tenantId();
        if (tenantId == null || !tenantId.equals(payloadTenantId)) {
            throw new UnreadableEventException("봉투와 내용의 지자체가 다릅니다: " + event.eventId());
        }
        try {
            return convert.apply(tenantId);
        } catch (IllegalArgumentException e) {
            throw new UnreadableEventException(String.valueOf(e.getMessage()));
        }
    }
}
