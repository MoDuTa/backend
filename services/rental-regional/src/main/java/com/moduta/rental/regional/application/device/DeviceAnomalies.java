package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.device.DeviceEvent;
import com.moduta.rental.regional.domain.device.TimeRange;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 단말 메시지에서 찾은 이상 건을 남긴다. 자전거·종류마다 하루 한 건이다(D-RNT-187). */
@Component
@RequiredArgsConstructor
class DeviceAnomalies {

    private final AnomalyRepository anomalies;

    void leaveBadSignature(DeviceMessage message, SignatureFault fault) {
        leave(AnomalyType.BAD_SIGNATURE, message, null, Map.of("reason", fault.name()));
    }

    void leaveBadEventSignature(DeviceMessage message, long eventSeq) {
        leave(
                AnomalyType.BAD_SIGNATURE,
                message,
                null,
                Map.of("reason", SignatureFault.EVENT_SIGNATURE.name(), "eventSeq", eventSeq));
    }

    void leaveNotOwned(DeviceMessage message, DeviceEvent event) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("eventSeq", event.eventSeq());
        evidence.put("eventType", event.type().name());
        evidence.put("rentalId", event.rentalId());
        evidence.put("requestId", event.requestId());
        leave(AnomalyType.NOT_OWNED, message, event.rentalId(), evidence);
    }

    void leaveUnauthorizedOpen(DeviceMessage message, TimeRange sentAt) {
        leave(
                AnomalyType.UNAUTHORIZED_OPEN,
                message,
                null,
                Map.of(
                        "reportedFrom",
                        sentAt.from().toString(),
                        "reportedTo",
                        sentAt.to().toString()));
    }

    private void leave(
            AnomalyType type, DeviceMessage message, @Nullable String relatedId, Map<String, Object> details) {
        Map<String, Object> evidence = new LinkedHashMap<>(details);
        evidence.put("deviceKey", message.key().toString());
        anomalies.insertIfAbsent(Anomaly.daily(type, message.bikeNo(), relatedId, evidence, message.receivedAt()));
    }
}
