package com.moduta.billing.infra.event.consume;

import com.moduta.billing.domain.UnprocessableEventException;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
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
        return convert(() -> convert.apply(tenantId));
    }

    /**
     * rental의 이벤트를 읽는다. 지자체 번호가 봉투에만 있어, 번호와 이용권의 지자체는 기능이 저장한 것과 대조한다.
     *
     * @param convert 봉투의 지자체 번호를 받아 값을 만든다
     */
    static <T> T readRental(EventEnvelope event, Function<String, T> convert) {
        @Nullable String tenantId = event.tenantId();
        if (tenantId == null) {
            throw new UnreadableEventException("봉투에 지자체가 없습니다: " + event.eventId());
        }
        return convert(() -> convert.apply(tenantId));
    }

    /** 회원이나 중앙 계정 단위 이벤트를 읽는다. 지자체에 속하지 않아 봉투의 지자체를 보지 않는다. */
    static <T> T readMember(Supplier<T> convert) {
        return convert(convert);
    }

    /** 기능이 반영할 수 없다고 한 이벤트를 재시도 없이 실패 토픽으로 보낸다. */
    static <T> void apply(T command, Consumer<T> feature) {
        try {
            feature.accept(command);
        } catch (UnprocessableEventException e) {
            throw new UnreadableEventException(String.valueOf(e.getMessage()));
        }
    }

    static <T> T require(@Nullable T value, String field) {
        if (value == null || (value instanceof String text && text.isBlank())) {
            throw new IllegalArgumentException("이벤트에 필요한 값이 없습니다: " + field);
        }
        return value;
    }

    private static <T> T convert(Supplier<T> convert) {
        try {
            return convert.get();
        } catch (IllegalArgumentException e) {
            throw new UnreadableEventException(String.valueOf(e.getMessage()));
        }
    }
}
