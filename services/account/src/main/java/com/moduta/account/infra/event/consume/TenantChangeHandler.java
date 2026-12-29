package com.moduta.account.infra.event.consume;

import com.moduta.account.application.staff.*;
import com.moduta.common.event.*;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-ACC-23 지자체 상태 변경 반영. 사본과 처리 표식을 함께 저장한 뒤 외부 세션을 동기화한다. */
@Component
@RequiredArgsConstructor
public class TenantChangeHandler {
    private final EventProcessor processor;
    private final PrepareTenantClosure prepare;
    private final ApplyTenantChange apply;
    private final FinishTenantChange finish;

    @KafkaListener(topics = "central.tenant.status-changed")
    public void handle(EventEnvelope event) {
        var change = TenantChange.read(event.tenantId(), event.payload(), false);
        var type = new EventType<>("EV-TNT-02", 1, JsonNode.class);
        if (!event.is(type) || event.schemaVersion() != type.schemaVersion())
            throw new com.moduta.common.event.consume.UnreadableEventException("지자체 상태 변경 이벤트의 종류와 버전을 확인해 주세요");
        prepare.execute(change, () -> processor.process(event, type, payload -> apply.execute(change)));
        if (change.apply()) finish.execute(change.tenant(), false);
    }
}
