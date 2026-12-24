package com.moduta.policy.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.policy.application.operating.CreateInitialPolicy;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-POL-11 신규 지자체 기본 정책 생성. EV-TNT-01에서 등록 상태를 확인한다. */
@Component
@RequiredArgsConstructor
public class TenantCreatedHandler {
    private static final EventType<JsonNode> CREATED = new EventType<>("EV-TNT-01", 1, JsonNode.class);
    private static final List<String> FLAGS = List.of(
            "isSelectable",
            "isMapVisible",
            "isPurchaseAllowed",
            "isRentalAllowed",
            "isPolicySaveAllowed",
            "isAccountManageAllowed",
            "isAssetRegistrationAllowed");

    private final EventProcessor events;
    private final CreateInitialPolicy create;

    @KafkaListener(topics = "central.tenant.created")
    public void handle(EventEnvelope event) {
        events.process(event, CREATED, payload -> {
            String id = payload.path("tenantId").asString("");
            String name = payload.path("tenantName").asString("");
            if (!payload.path("tenantId").isString()
                    || !id.matches("[0-9]{3}")
                    || "000".equals(id)
                    || !id.equals(event.tenantId())
                    || !payload.path("tenantName").isString()
                    || name.isBlank()
                    || name.indexOf(0) >= 0) {
                throw new UnreadableEventException("EV-TNT-01 지자체 번호 또는 이름이 올바르지 않습니다");
            }
            if (!"REGISTERED".equals(payload.path("operationStatus").asString(""))
                    || !first(payload.path("infoChangeNo"))
                    || !first(payload.path("appliedNo"))
                    || !first(payload.path("latestChangeNo"))) {
                throw new UnreadableEventException("EV-TNT-01 등록 상태 또는 변경 번호가 올바르지 않습니다");
            }
            for (String flag : FLAGS) {
                JsonNode value = payload.path("flags").path(flag);
                if (!value.isBoolean() || value.asBoolean()) {
                    throw new UnreadableEventException("EV-TNT-01 등록 대기 판정값이 올바르지 않습니다");
                }
            }
            try {
                OffsetDateTime.parse(payload.path("appliedAt").asString(""));
            } catch (DateTimeParseException e) {
                throw new UnreadableEventException("EV-TNT-01 등록 시각이 올바르지 않습니다");
            }
            create.execute(id, name);
        });
    }

    private static boolean first(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() && value.asInt() == 1;
    }
}
