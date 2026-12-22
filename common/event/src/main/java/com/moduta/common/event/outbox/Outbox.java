package com.moduta.common.event.outbox;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.number.BusinessNumbers;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * 보낼 이벤트를 업무 변경과 같은 트랜잭션에 넣는다. Kafka로는 {@link OutboxRelay}가 커밋된 뒤에 보낸다(디렉터리 설계 4.12).
 *
 * <pre>{@code
 * outbox.add(OutboxEvent.of(PASS_ISSUED, "pass-issued", pass.getPassId(), payload).withTenant(tenantId));
 * }</pre>
 */
public class Outbox {

    private static final Logger log = LoggerFactory.getLogger(Outbox.class);

    private final OutboxStore store;
    private final DeploymentNames names;
    private final BusinessNumbers numbers;
    private final Clock clock;
    private final JsonMapper json;
    private final List<String> topics;

    Outbox(
            OutboxStore store,
            DeploymentNames names,
            BusinessNumbers numbers,
            Clock clock,
            JsonMapper json,
            List<String> topics) {
        this.store = store;
        this.names = names;
        this.numbers = numbers;
        this.clock = clock;
        this.json = json;
        this.topics = topics;
    }

    /**
     * 이벤트를 넣는다. 업무가 되돌려지면 이벤트도 함께 사라진다.
     *
     * @return 이벤트 번호
     */
    public UUID add(OutboxEvent<?> event) {
        requireTransaction();
        if (!topics.contains(event.topic())) {
            throw new IllegalArgumentException("moduta.outbox.topics에 없는 토픽입니다: " + event.topic());
        }
        Instant now = clock.instant();
        Instant occurredAt = event.occurredAt();
        UUID eventId = numbers.nextUuid();
        store.insert(
                new OutboxStore.Row(
                        eventId,
                        event.type().code(),
                        event.type().schemaVersion(),
                        names.topic(event.topic()),
                        event.messageKey(),
                        tenantId(event.tenantId()),
                        json.writeValueAsString(event.payload()),
                        occurredAt == null ? now : occurredAt,
                        0),
                now);
        // 지금 처리 중인 요청 번호나 원인 이벤트와 한 줄에 찍혀 다음 이벤트로 이어 볼 수 있다(디렉터리 설계 7.9)
        log.atInfo()
                .addKeyValue("outboxEventId", eventId)
                .addKeyValue("outboxEventType", event.type().code())
                .log("이벤트를 아웃박스에 넣었습니다: {} {}", event.type().code(), eventId);
        return eventId;
    }

    /**
     * 이미 보냈거나 보내지 못한 이벤트를 같은 이벤트 번호와 내용으로 다시 보낸다.
     *
     * @return 다시 보낼 줄이 없으면(이미 기다리는 중이거나 지워졌으면) false
     */
    public boolean resend(UUID eventId) {
        requireTransaction();
        return store.reopen(eventId, clock.instant());
    }

    private @Nullable String tenantId(@Nullable TenantId target) {
        TenantId own = names.tenantId().orElse(null);
        if (own != null && target != null && !own.equals(target)) {
            throw new IllegalArgumentException("지역 서비스는 자기 지자체의 이벤트만 보냅니다: " + target);
        }
        TenantId tenantId = own != null ? own : target;
        return tenantId == null ? null : tenantId.value();
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("이벤트는 업무 변경과 같은 트랜잭션에서 넣어야 합니다");
        }
    }
}
