package com.moduta.common.event.outbox;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * 보낼 이벤트 한 건. 값은 자기 API 명세서 4장의 이벤트 표를 따른다.
 *
 * @param topic 앞부분을 뺀 토픽 이름({@code ride-ended}). {@code moduta.outbox.topics}에도 적는다
 * @param messageKey 같은 대상의 이벤트를 모으는 값(대여 번호 등)
 * @param tenantId 대상 지자체. 지역 서비스는 비워 두면 자기 번호가 들어간다. 중앙 서비스는 지자체와 무관할 때만 비운다
 * @param occurredAt 일이 일어난 시각. 비워 두면 지금이다
 */
public record OutboxEvent<T>(
        EventType<T> type,
        String topic,
        String messageKey,
        @Nullable TenantId tenantId,
        @Nullable Instant occurredAt,
        T payload) {

    public static <T> OutboxEvent<T> of(EventType<T> type, String topic, String messageKey, T payload) {
        return new OutboxEvent<>(type, topic, messageKey, null, null, payload);
    }

    public OutboxEvent<T> withTenant(TenantId tenantId) {
        return new OutboxEvent<>(type, topic, messageKey, tenantId, occurredAt, payload);
    }

    public OutboxEvent<T> withOccurredAt(Instant occurredAt) {
        return new OutboxEvent<>(type, topic, messageKey, tenantId, occurredAt, payload);
    }
}
