package com.moduta.common.event.consume;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import java.time.Clock;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 받은 이벤트를 한 번만 처리한다(디렉터리 설계 4.11의 5번, 4.12).
 *
 * <pre>{@code
 * @KafkaListener(topics = "central.payment.payment-completed")
 * void handle(EventEnvelope event) {
 *     events.process(event, PAYMENT_COMPLETED, payload -> confirmPurchase.execute(mapper.toCommand(payload)));
 * }
 * }</pre>
 *
 * <ul>
 *   <li>중복 기록과 업무 변경을 한 트랜잭션에 넣는다. 업무 안에서 다른 서비스를 부르지 않는다.
 *   <li>지역 서비스는 다른 지자체의 이벤트를 버린다.
 *   <li>업무 거절({@link BusinessException})은 처리한 것으로 끝낸다. 5xx 거절과 그 밖의 예외는 다시 던져 재시도 토픽으로 보낸다.
 *   <li>거절을 기록하기 전에 같은 이벤트가 다시 오면 업무 판정을 다시 한다. 그래도 업무 변경은 많아야 한 번 반영된다.
 * </ul>
 */
public class EventProcessor {

    private static final Logger log = LoggerFactory.getLogger(EventProcessor.class);

    private final @Nullable ProcessedEventStore store;
    private final TransactionTemplate transaction;
    private final DeploymentNames names;
    private final BusinessNumbers numbers;
    private final Clock clock;
    private final JsonMapper json;

    EventProcessor(
            @Nullable ProcessedEventStore store,
            TransactionTemplate transaction,
            DeploymentNames names,
            BusinessNumbers numbers,
            Clock clock,
            JsonMapper json) {
        this.store = store;
        this.transaction = transaction;
        this.names = names;
        this.numbers = numbers;
        this.clock = clock;
        this.json = json;
    }

    /**
     * 처음 온 이벤트면 처리한다.
     *
     * @param type 처리기가 아는 종류와 판. 다르면 실패 토픽으로 보낸다. 한 토픽에 여러 종류가 오면 처리기가 {@link EventEnvelope#is}로 먼저 가른다
     * @param action 기능 호출
     */
    public <T> void process(EventEnvelope event, EventType<T> type, Consumer<T> action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("이벤트 처리는 트랜잭션 밖에서 시작해야 합니다. 업무 거절을 따로 기록할 수 없습니다");
        }
        TenantId own = names.tenantId().orElse(null);
        if (own != null && event.tenantId() != null && !own.value().equals(event.tenantId())) {
            return;
        }
        LogContext.put(LogContext.REQUEST_ID, numbers.next());
        LogContext.put(LogContext.SERVICE, names.serviceName());
        LogContext.put(LogContext.TENANT_ID, own == null ? event.tenantId() : own.value());
        LogContext.put(LogContext.EVENT_ID, event.eventId().toString());
        LogContext.put(LogContext.EVENT_TYPE, event.eventType());
        try {
            handleOnce(event, read(event, type), action);
        } catch (RuntimeException e) {
            // 자세한 원인은 재시도를 정하는 쪽이 남긴다. 여기서는 어느 이벤트인지 찾을 수 있게 한다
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
            throw UnreadableEventException.at("이벤트 내용을 읽지 못했습니다: " + event.eventType(), e);
        }
    }

    private <T> void handleOnce(EventEnvelope event, T payload, Consumer<T> action) {
        try {
            transaction.executeWithoutResult(status -> {
                if (record(event)) {
                    action.accept(payload);
                }
            });
        } catch (BusinessException e) {
            if (e.getErrorCode().getStatus() >= 500) {
                throw e;
            }
            // 되돌린 뒤 기록하기 전에 다른 pod가 같은 이벤트를 처리했을 수 있다. 여기서 바꾼 것은 모두 되돌렸으므로 업무는 한 번만 반영된다
            if (Boolean.TRUE.equals(transaction.execute(status -> record(event)))) {
                log.info("이벤트를 업무 거절로 끝냈습니다: {}", e.getErrorCode().name());
            } else {
                log.info(
                        "이 pod에서는 업무 거절했지만 다른 pod가 먼저 처리한 이벤트입니다: {}",
                        e.getErrorCode().name());
            }
        }
    }

    private boolean record(EventEnvelope event) {
        return store == null || store.insertIfAbsent(event, clock.instant());
    }
}
