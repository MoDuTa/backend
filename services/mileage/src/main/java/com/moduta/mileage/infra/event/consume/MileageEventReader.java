package com.moduta.mileage.infra.event.consume;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * mileage Kafka 수신 이벤트 봉투 검증·역직렬화·로그 컨텍스트 도우미.
 *
 * <p>mileage는 공통 processed_event를 쓰지 않고, 트랜잭션 밖 HTTP 호출(API-TNT-29·31)과
 * 커밋 후 대여소 재판정(D-MIL-21)을 수행하므로 트랜잭션을 감싸지 않고 역직렬화만 공통 처리한다.
 */
@Component
@RequiredArgsConstructor
public class MileageEventReader {

    private static final Logger log = LoggerFactory.getLogger(MileageEventReader.class);

    private final DeploymentNames names;
    private final BusinessNumbers numbers;
    private final JsonMapper json;

    public <T> void dispatch(EventEnvelope event, EventType<T> type, Consumer<T> action) {
        LogContext.put(LogContext.REQUEST_ID, numbers.next());
        LogContext.put(LogContext.SERVICE, names.serviceName());
        LogContext.put(LogContext.TENANT_ID, event.tenantId());
        LogContext.put(LogContext.EVENT_ID, event.eventId().toString());
        LogContext.put(LogContext.EVENT_TYPE, event.eventType());
        try {
            T payload = read(event, type);
            action.accept(payload);
        } catch (RuntimeException e) {
            log.warn("이벤트를 처리하지 못했습니다: {} {}", event.eventType(), event.eventId(), e);
            throw e;
        } finally {
            LogContext.clear();
        }
    }

    private <T> T read(EventEnvelope event, EventType<T> type) {
        if (!event.is(type) || event.schemaVersion() != type.schemaVersion()) {
            throw new UnreadableEventException("모르는 이벤트입니다: %s 판 %d(아는 것은 %s 판 %d)"
                    .formatted(event.eventType(), event.schemaVersion(), type.code(), type.schemaVersion()));
        }
        try {
            return json.treeToValue(event.payload(), type.payloadType());
        } catch (JacksonException e) {
            throw new UnreadableEventException("이벤트 내용을 읽지 못했습니다: " + event.eventType() + " (" + e.getMessage() + ")");
        }
    }
}
