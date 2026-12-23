package com.moduta.station.infra.event.consume;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.copy.ApplyTenantName;
import com.moduta.station.application.copy.ApplyTenantSnapshot;
import com.moduta.station.application.copy.ReconcileTenantSnapshot;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-12 지자체 상태·정보 변경 반영. 관할 지역의 변경만 처리한다. */
@Component
@Profile("!test")
@RequiredArgsConstructor
public class TenantChangeHandler {
    public static final String STATUS_TOPIC = "central.tenant.status-changed";
    public static final String NAME_TOPIC = "central.tenant.info-changed";

    private final JsonMapper json;
    private final DeploymentNames names;
    private final ApplyTenantSnapshot status;
    private final ApplyTenantName name;
    private final ReconcileTenantSnapshot reconcile;

    @KafkaListener(topics = STATUS_TOPIC, groupId = "#{@deploymentNames.consumerGroup()}")
    public void onStatus(String message) {
        JsonNode event = localEvent(message, "EV-TNT-02");
        if (event == null) return;
        try {
            JsonNode payload = payload(event, "EV-TNT-02");
            if (!status.execute(payload).needsReconciliation()) {
                return;
            }
        } catch (BusinessException | MessageConversionException e) {
            // 사본을 복구했더라도 잘못된 통지 자체는 실패 토픽에 보존한다.
            status.requireReconciliation();
            reconcile.execute(false);
            if (e instanceof MessageConversionException malformed) throw malformed;
            throw new MessageConversionException("EV-TNT-02 지자체 상태 통지 필수값 누락 또는 모순", e);
        }
        // 적용 확정·등록 차단을 먼저 커밋한다. 원본을 기다리는 동안 등록을 다시 허용하지 않는다.
        reconcile.execute(false);
    }

    @KafkaListener(topics = NAME_TOPIC, groupId = "#{@deploymentNames.consumerGroup()}")
    public void onName(String message) {
        JsonNode event = localEvent(message, "EV-TNT-03");
        if (event == null) return;
        try {
            name.execute(payload(event, "EV-TNT-03"), false);
        } catch (BusinessException e) {
            throw new MessageConversionException("EV-TNT-03 지자체 번호·이름 또는 정보 변경 번호 오류", e);
        }
    }

    /** 다른 지자체의 정상적인 봉투만 건너뛴다. 형식 오류는 재시도 없이 실패 토픽으로 보낸다. */
    private @Nullable JsonNode localEvent(String message, String expectedType) {
        JsonNode event;
        try {
            event = json.readTree(message);
        } catch (JacksonException e) {
            throw new MessageConversionException(expectedType + " 통지 JSON 형식 오류");
        }
        JsonNode region = event.path("tenantId");
        if (!region.isString() || !region.asString().matches("[0-9]{3}")) {
            throw new MessageConversionException(expectedType + " 봉투의 지자체 번호 오류");
        }
        String tenantId = names.tenantId().orElseThrow().value();
        return tenantId.equals(region.asString()) ? event : null;
    }

    private static JsonNode payload(JsonNode event, String expectedType) {
        String tenantId = event.path("tenantId").asString();
        JsonNode version = event.path("schemaVersion");
        if (!version.isIntegralNumber() || !version.canConvertToInt() || version.asInt() != 1) {
            throw new MessageConversionException(expectedType + " 지원하지 않는 schemaVersion");
        }
        if (!expectedType.equals(event.path("eventType").asString(""))) {
            throw new MessageConversionException(expectedType + " 토픽과 이벤트 종류 불일치");
        }
        JsonNode payload = event.path("payload");
        JsonNode payloadTenant = payload.path("tenantId");
        // 관할이 확인된 본문의 누락은 다른 필수값과 함께 처리한다. 상태는 원본을 대조하고 이름은 일일 대조를 기다린다.
        if (!payloadTenant.isMissingNode()
                && !payloadTenant.isNull()
                && (!payloadTenant.isString() || !tenantId.equals(payloadTenant.asString()))) {
            throw new MessageConversionException(expectedType + " 본문의 지자체 번호 불일치");
        }
        return payload;
    }
}
