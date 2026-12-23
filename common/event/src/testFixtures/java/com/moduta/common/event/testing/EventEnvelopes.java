package com.moduta.common.event.testing;

import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.event.EventEnvelope;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** 받는 이벤트의 시험 봉투. 보내는 서비스 API 명세서의 예시를 그대로 넣는다. */
public final class EventEnvelopes {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private EventEnvelopes() {}

    /**
     * 새 이벤트 번호로 봉투를 만든다. 판은 1이고 일이 일어난 시각은 2026-12-22 09:00이다.
     *
     * @param tenantId 지자체 번호. 지자체와 무관한 이벤트면 null
     * @param payloadJson 이벤트 내용의 JSON
     */
    public static EventEnvelope of(String eventType, @Nullable String tenantId, String payloadJson) {
        return new EventEnvelope(
                UUID.fromString(TestNumbers.next()),
                eventType,
                1,
                OffsetDateTime.parse("2026-12-22T09:00:00+09:00"),
                tenantId,
                JSON.readTree(payloadJson));
    }
}
