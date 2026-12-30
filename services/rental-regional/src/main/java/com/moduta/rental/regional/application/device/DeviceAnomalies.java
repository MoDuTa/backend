package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.device.DeviceEvent;
import com.moduta.rental.regional.domain.device.TimeRange;
import java.time.OffsetDateTime;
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

    void leaveBadSignature(DeviceSource source, SignatureFault fault) {
        leave(AnomalyType.BAD_SIGNATURE, source, null, Map.of("reason", fault.name()));
    }

    void leaveBadEventSignature(DeviceSource source, long eventSeq) {
        leave(
                AnomalyType.BAD_SIGNATURE,
                source,
                null,
                Map.of("reason", SignatureFault.EVENT_SIGNATURE.name(), "eventSeq", eventSeq));
    }

    /** 앱이 전달한 증거 가운데 풀 수 없는 것 */
    void leaveBadEvidence(String bikeNo, SignatureFault fault, OffsetDateTime now) {
        anomalies.insertIfAbsent(
                Anomaly.daily(AnomalyType.BAD_SIGNATURE, bikeNo, null, Map.of("reason", fault.name()), now));
    }

    /** 단말 응답이나 거절이 가리키는 요청이 그 자전거의 것도 그 단말이 승인한 것도 아님 */
    void leaveNotOwnedRequest(DeviceSource source, String requestId) {
        leave(AnomalyType.NOT_OWNED, source, requestId, Map.of("requestId", requestId));
    }

    void leaveNotOwned(DeviceSource source, DeviceEvent event) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("eventSeq", event.eventSeq());
        evidence.put("eventType", event.type().name());
        evidence.put("rentalId", event.rentalId());
        evidence.put("requestId", event.requestId());
        leave(AnomalyType.NOT_OWNED, source, event.rentalId(), evidence);
    }

    void leaveUnauthorizedOpen(DeviceSource source, TimeRange sentAt) {
        leave(
                AnomalyType.UNAUTHORIZED_OPEN,
                source,
                null,
                Map.of(
                        "reportedFrom",
                        sentAt.from().toString(),
                        "reportedTo",
                        sentAt.to().toString()));
    }

    private void leave(AnomalyType type, DeviceSource source, @Nullable String relatedId, Map<String, Object> details) {
        Map<String, Object> evidence = new LinkedHashMap<>(details);
        evidence.put("deviceKey", source.key().toString());
        anomalies.insertIfAbsent(Anomaly.daily(type, source.bikeNo(), relatedId, evidence, source.receivedAt()));
    }
}
