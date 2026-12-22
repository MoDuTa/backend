package com.moduta.station.infra.event.consume;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.copy.ApplyTenantName;
import com.moduta.station.application.copy.ApplyTenantSnapshot;
import com.moduta.station.application.copy.ReconcileTenantSnapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-12 지자체 상태·정보 변경 반영. 관할 지역의 변경만 처리한다. */
@Slf4j
@Component
@Profile("!test")
@RequiredArgsConstructor
public class TenantChangeHandler {
    private final JsonMapper json;
    private final DeploymentNames names;
    private final ApplyTenantSnapshot status;
    private final ApplyTenantName name;
    private final ReconcileTenantSnapshot reconcile;

    @KafkaListener(topics = "central.tenant.status-changed", groupId = "#{@deploymentNames.consumerGroup()}")
    public void onStatus(String message) {
        JsonNode event = json.readTree(message);
        if (!accepts(event, "EV-TNT-02")) {
            return;
        }
        try {
            if (!status.execute(event.path("payload"), false)) {
                return;
            }
        } catch (BusinessException e) {
            log.warn("불완전한 지자체 상태 통지. 원본으로 대조합니다.");
        }
        // 적용 확정·등록 차단을 먼저 커밋한다. 원본을 기다리는 동안 등록을 다시 허용하지 않는다.
        reconcile.execute(false);
    }

    @KafkaListener(topics = "central.tenant.info-changed", groupId = "#{@deploymentNames.consumerGroup()}")
    public void onName(String message) {
        JsonNode event = json.readTree(message);
        if (!accepts(event, "EV-TNT-03")) {
            return;
        }
        try {
            name.execute(event.path("payload"), false);
        } catch (BusinessException e) {
            log.warn("불완전한 지자체 이름 통지. 일일 대조에서 원본을 확인합니다.");
        }
    }

    private boolean accepts(JsonNode event, String expectedType) {
        String tenantId = names.tenantId().orElseThrow().value();
        JsonNode payloadTenant = event.path("payload").path("tenantId");
        return event.path("schemaVersion").asInt(0) == 1
                && expectedType.equals(event.path("eventType").asString(""))
                && tenantId.equals(event.path("tenantId").asString(""))
                && (payloadTenant.isMissingNode() || tenantId.equals(payloadTenant.asString("")));
    }
}
