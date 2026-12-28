package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.device.BeaconSighting;
import com.moduta.simulator.domain.device.DeviceEvent;
import com.moduta.simulator.domain.device.DeviceEventType;
import com.moduta.simulator.domain.device.GpsPoint;
import com.moduta.simulator.domain.device.LockState;
import com.moduta.simulator.domain.device.PermitPurpose;
import com.moduta.simulator.domain.device.SeenBeacon;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.UnlockRecord;
import com.moduta.simulator.domain.device.UnlockResult;
import com.moduta.simulator.domain.device.VirtualDevice;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 가상 단말이 서명하는 JSON(Rent API 명세서 1.3). 항목의 이름과 순서는 공유 샘플과 같다.
 *
 * <p>값이 없는 항목은 null로 적는다. '없음'으로 정한 발급 번호, 단말 난수, 단말 임시 공개키만 항목째 뺀다.
 */
final class DeviceMessages {

    /** 서비스의 JSON 설정이 바뀌어도 서명하는 바이트는 바뀌지 않게 따로 둔다. */
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 가상 단말은 배터리가 줄지 않는다. */
    private static final int BATTERY_PERCENT = 100;
    /** 해제를 실행하지 않았거나 결과를 남기지 못한 요청의 결과 */
    private static final String NO_RESULT = "NONE";

    private DeviceMessages() {}

    static byte[] bytes(ObjectNode node) {
        return JSON.writeValueAsBytes(node);
    }

    /** 허가 토큰에 답하는 단말 응답. 난수를 내지 않았으면 두 값이 null이다. */
    static ObjectNode response(
            PermitToken token,
            VirtualDevice device,
            @Nullable String deviceNonce,
            @Nullable String ephemeralPublicKey,
            boolean hasSession,
            List<ObjectNode> recentEvents,
            OffsetDateTime now) {
        ObjectNode node = responseHead(token.purpose().name(), device, token.requestId());
        node.put("issueNo", token.issueNo());
        if (deviceNonce != null && ephemeralPublicKey != null) {
            node.put("deviceNonce", deviceNonce).put("ephemeralPublicKey", ephemeralPublicKey);
        }
        return responseTail(node, device, hasSession, recentEvents, now);
    }

    /** 세션 종료 증거. 허가 토큰 없이 만든 단말 응답이다(D-SIM-28). */
    static ObjectNode sessionEndResponse(
            VirtualDevice device, String requestId, ObjectNode sessionEndEvent, OffsetDateTime now) {
        ObjectNode node = responseHead(DeviceEventType.SESSION_END.name(), device, requestId);
        return responseTail(node, device, false, List.of(sessionEndEvent), now);
    }

    static ObjectNode notExecutedProof(VirtualDevice device, Permit permit, String permitRef, OffsetDateTime now) {
        ObjectNode node = responseHead(permit.getPurpose().name(), device, permit.getRequestId())
                .put("deviceNonce", permit.getEncodedNonce())
                .put("permitRef", permitRef);
        return bootTime(node, device, now);
    }

    /** 봉인할 미전송 사건 묶음 */
    static ObjectNode sealedRecords(List<DeviceEvent> events) {
        ObjectNode node = JSON.createObjectNode();
        ArrayNode array = node.putArray("events");
        for (DeviceEvent event : events) {
            SignedValue signed = event.getSigned();
            array.addObject().put("signedPayload", signed.encodedPayload()).put("signature", signed.encodedSignature());
        }
        return node;
    }

    /** API-RNT-11의 메시지 서명 대상 */
    static ObjectNode eventReport(VirtualDevice device, List<DeviceEvent> events, OffsetDateTime now) {
        ObjectNode node = bootTime(JSON.createObjectNode().put("bikeNo", device.getBikeNo()), device, now);
        putEventSeqs(node, events);
        return node;
    }

    /** API-RNT-12의 메시지 서명 대상 */
    static ObjectNode statusReport(
            VirtualDevice device,
            boolean hasSession,
            List<GpsPoint> gps,
            List<UnlockRecord> unlockRecords,
            BeaconSighting beacons,
            int rssi,
            List<DeviceEvent> events,
            OffsetDateTime now) {
        ObjectNode node = bootTime(JSON.createObjectNode().put("bikeNo", device.getBikeNo()), device, now)
                .put("lockState", device.getLockState().name())
                .put("hasSession", hasSession)
                .put("batteryPercent", BATTERY_PERCENT);
        ArrayNode points = node.putArray("gps");
        gps.forEach(point -> points.add(position(point).put("elapsedMs", device.elapsedMsAt(point.measuredAt()))));
        ArrayNode records = node.putArray("unlockRecords");
        for (UnlockRecord unlockRecord : unlockRecords) {
            UnlockResult result = unlockRecord.result();
            records.addObject()
                    .put("requestId", unlockRecord.requestId())
                    .put("isExecuted", unlockRecord.isExecuted())
                    .put("result", result == null ? NO_RESULT : result.name());
        }
        node.set("beacon", seenBeacon(beacons.own(), rssi, device));
        node.set("otherBeacon", seenBeacon(beacons.other(), rssi, device));
        putEventSeqs(node, events);
        return node;
    }

    static ObjectNode event(
            long eventSeq,
            DeviceEventType eventType,
            @Nullable String rentalId,
            @Nullable String requestId,
            long bootNo,
            @Nullable Long elapsedMs,
            ObjectNode content) {
        ObjectNode node = JSON.createObjectNode()
                .put("eventSeq", eventSeq)
                .put("eventType", eventType.name())
                .put("rentalId", rentalId)
                .put("requestId", requestId)
                .put("bootNo", bootNo)
                .put("elapsedMs", elapsedMs);
        node.set("content", content);
        return node;
    }

    /** 저장한 사건의 원문. 담긴 값과 순서를 그대로 옮긴다. */
    static ObjectNode original(DeviceEvent event) {
        return (ObjectNode) JSON.readTree(event.getSigned().getPayload());
    }

    static ObjectNode unlockExecContent(PermitPurpose purpose, @Nullable String deviceNonce) {
        return JSON.createObjectNode().put("purpose", purpose.name()).put("deviceNonce", deviceNonce);
    }

    static ObjectNode unlockResultContent(PermitPurpose purpose, UnlockResult result, @Nullable String deviceNonce) {
        return JSON.createObjectNode()
                .put("purpose", purpose.name())
                .put("result", result.name())
                .put("deviceNonce", deviceNonce);
    }

    static ObjectNode tempUnlockContent(UnlockResult result) {
        return JSON.createObjectNode().put("result", result.name());
    }

    static ObjectNode lockResultContent(
            boolean isLeverLocked, boolean isSessionDiscarded, BeaconSighting beacons, int rssi, List<GpsPoint> gps) {
        ObjectNode node = JSON.createObjectNode()
                .put("isLeverLocked", isLeverLocked)
                .put("isSessionDiscarded", isSessionDiscarded);
        node.set("beacon", beacon(beacons.own(), rssi));
        node.set("otherBeacon", beacon(beacons.other(), rssi));
        ArrayNode points = node.putArray("gps");
        gps.forEach(point -> points.add(position(point)));
        return node;
    }

    static ObjectNode sessionEndContent() {
        return JSON.createObjectNode().put("reason", "APP_REQUEST");
    }

    private static void putEventSeqs(ObjectNode node, List<DeviceEvent> events) {
        ArrayNode seqs = node.putArray("eventSeqs");
        events.forEach(event -> seqs.add(event.getEventSeq()));
    }

    private static ObjectNode position(GpsPoint point) {
        return JSON.createObjectNode()
                .put("latitude", point.latitude().doubleValue())
                .put("longitude", point.longitude().doubleValue())
                .put("horizontalErrorM", point.horizontalErrorM().doubleValue());
    }

    private static @Nullable ObjectNode beacon(@Nullable SeenBeacon beacon, int rssi) {
        return beacon == null
                ? null
                : JSON.createObjectNode()
                        .put("tenantId", beacon.tenantId())
                        .put("beaconId", beacon.beaconId())
                        .put("rssi", rssi);
    }

    /** 상태 보고의 비콘에는 인식한 때도 담는다. 지금 부팅에서 인식한 것만 온다. */
    private static @Nullable ObjectNode seenBeacon(@Nullable SeenBeacon seen, int rssi, VirtualDevice device) {
        ObjectNode node = beacon(seen, rssi);
        return seen == null || node == null ? null : bootTime(node, device, seen.seenAt());
    }

    private static ObjectNode responseHead(String purpose, VirtualDevice device, String requestId) {
        return JSON.createObjectNode()
                .put("purpose", purpose)
                .put("bikeNo", device.getBikeNo())
                .put("requestId", requestId);
    }

    private static ObjectNode responseTail(
            ObjectNode node,
            VirtualDevice device,
            boolean hasSession,
            List<ObjectNode> recentEvents,
            OffsetDateTime now) {
        LockState lockState = device.getLockState();
        node.put("lockState", lockState.name()).put("hasSession", hasSession);
        node.putArray("recentEvents").addAll(recentEvents);
        return bootTime(node, device, now);
    }

    private static ObjectNode bootTime(ObjectNode node, VirtualDevice device, OffsetDateTime now) {
        return node.put("bootNo", device.getBootNo()).put("elapsedMs", device.elapsedMsAt(now));
    }
}
