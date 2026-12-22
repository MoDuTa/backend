package com.moduta.common.event;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * 받은 이벤트의 봉투(공통 API·DB 규격 4.2).
 *
 * @param tenantId 지자체와 무관한 이벤트면 null이다
 * @param payload 보낸 서비스의 내용 그대로. {@link com.moduta.common.event.consume.EventProcessor}가 자기 형식으로 바꾼다
 */
public record EventEnvelope(
        UUID eventId,
        String eventType,
        int schemaVersion,
        OffsetDateTime occurredAt,
        @Nullable String tenantId,
        JsonNode payload) {

    @SuppressWarnings("NullAway") // JSON에서 만들어질 때는 비어 있을 수 있다
    public EventEnvelope {
        if (eventId == null || eventType == null || occurredAt == null || payload == null || !payload.isObject()) {
            throw new IllegalArgumentException("이벤트 봉투에 필요한 값이 없습니다");
        }
    }

    public boolean is(EventType<?> type) {
        return type.code().equals(eventType);
    }
}
