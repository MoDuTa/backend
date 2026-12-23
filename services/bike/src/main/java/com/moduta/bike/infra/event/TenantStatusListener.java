package com.moduta.bike.infra.event;

import com.moduta.bike.application.ApplyTenantStatus;
import com.moduta.bike.application.ReconcileTenantStatus;
import com.moduta.bike.application.TenantStatusInput;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import java.time.DateTimeException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-BIK-10 공통 중복 방지와 재시도를 사용해 관할 EV-TNT-02를 반영한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantStatusListener {
    private static final EventType<JsonNode> STATUS_CHANGED = new EventType<>("EV-TNT-02", 1, JsonNode.class);
    private final EventProcessor events;
    private final DeploymentNames deployment;
    private final TenantStatusInput input;
    private final ApplyTenantStatus apply;
    private final ReconcileTenantStatus reconcile;

    @KafkaListener(topics = "central.tenant.status-changed", groupId = "#{@deploymentNames.consumerGroup()}")
    public void handle(EventEnvelope event) {
        String region = deployment.tenantId().orElseThrow().value();
        if (event.tenantId() == null) throw new MessageConversionException("EV-TNT-02 지자체 번호 누락");
        if (!region.equals(event.tenantId())) return;
        events.process(event, STATUS_CHANGED, data -> {
            try {
                apply.execute(input.event(data, region));
            } catch (IllegalArgumentException | DateTimeException e) {
                throw new MessageConversionException("EV-TNT-02 상태 형식 또는 판정 오류", e);
            }
        });
        try {
            reconcile.execute(false);
        } catch (BusinessException e) {
            log.warn("지자체 상태 대조를 다음 원본 확인까지 보류합니다.");
        }
    }
}
