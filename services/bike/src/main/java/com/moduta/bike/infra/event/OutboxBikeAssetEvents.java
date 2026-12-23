package com.moduta.bike.infra.event;

import com.moduta.bike.application.port.BikeAssetEvents;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-BIK-01 단말 연결 전 EV-BIK-01을 업무 저장과 같이 발송 대기에 넣는다. */
@Component
@RequiredArgsConstructor
class OutboxBikeAssetEvents implements BikeAssetEvents {
    private static final EventType<JsonNode> ASSET_CHANGED = new EventType<>("EV-BIK-01", 1, JsonNode.class);
    private final Outbox outbox;
    private final JsonMapper json;

    @Override
    public void registered(String tenantId, String bikeNo) {
        var payload = json.createObjectNode()
                .put("bikeNo", bikeNo)
                .put("tenantId", tenantId)
                .put("bikeVersion", 1)
                .put("operationStatus", "ACTIVE")
                .putNull("currentPublicKey")
                .putNull("previousPublicKey")
                .putNull("previousKeyExpiresAt");
        payload.set("reasons", json.valueToTree(List.of()));
        outbox.add(OutboxEvent.of(ASSET_CHANGED, "asset-changed", bikeNo, payload));
    }
}
