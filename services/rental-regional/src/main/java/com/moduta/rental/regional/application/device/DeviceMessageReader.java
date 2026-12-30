package com.moduta.rental.regional.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.device.DeviceEvent;
import com.moduta.rental.regional.domain.device.DeviceEventType;
import com.moduta.rental.regional.domain.device.DeviceResponse;
import com.moduta.rental.regional.domain.device.DeviceTime;
import com.moduta.rental.regional.domain.device.LockRecord;
import com.moduta.rental.regional.domain.device.LockRecord.Fix;
import com.moduta.rental.regional.domain.device.NotExecutedProof;
import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.device.ReceivedVia;
import com.moduta.rental.regional.domain.device.SignedValue;
import com.moduta.rental.regional.domain.device.StatusReport;
import com.moduta.rental.regional.domain.device.StatusReport.BeaconId;
import com.moduta.rental.regional.domain.device.StatusReport.SeenBeacon;
import com.moduta.rental.regional.domain.device.UnlockRecord;
import com.moduta.rental.regional.domain.device.UnlockResult;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 서명을 확인한 바이트를 API 명세서 1.3과 2.12의 항목으로 푼다. 계약과 다르면 400으로 거절한다. */
@Slf4j
@Component
@RequiredArgsConstructor
class DeviceMessageReader {

    private static final Pattern ID = Pattern.compile("[0-9A-Za-z-]{1,40}");
    /** Station이 정한 고정 비콘 번호(Station API 명세서 1장). DB가 담지 못하는 문자만 더 막는다. */
    private static final Pattern BEACON_ID =
            Pattern.compile("(?!000)[0-9]{3}-[\\S&&[^\\x00\\p{Cs}]]{1,36}", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern CODE = Pattern.compile("[A-Z_]{1,30}");
    /** 형식을 다른 곳에서 확인하는 값. 저장하지 않고 비교하거나 푸는 데만 쓴다. */
    private static final Pattern ANY = Pattern.compile("[\\x20-\\x7e]{1,8192}");

    private static final Pattern TENANT_ID = Pattern.compile("[0-9]{3}");
    /** 한 번 켜진 단말이 넘을 수 없는 시간. 시각 계산이 DB가 담을 수 있는 범위를 벗어나지 않게 한다. */
    private static final long MAX_ELAPSED_MS = Duration.ofDays(3650).toMillis();

    /** 잠금 결과에 싣는 최근 GPS의 수(API 명세서 1.3) */
    private static final int MAX_LOCK_GPS = 5;

    private final JsonMapper json;

    EventReport readEventReport(DeviceMessage message) {
        return read(message.body(), fields -> {
            requireBike(fields, message.bikeNo());
            return new EventReport(readTime(fields), readEventSeqs(fields));
        });
    }

    StatusReport readStatusReport(DeviceMessage message) {
        return read(message.body(), fields -> {
            requireBike(fields, message.bikeNo());
            // 세션 보유 여부는 판정에 쓰지 않아 형식만 본다
            fields.flag("hasSession");
            return new StatusReport(
                    readTime(fields),
                    LockState.valueOf(fields.text("lockState", CODE)) == LockState.OPEN,
                    (int) fields.number("batteryPercent", 0, 100),
                    readLatestPosition(fields.objects("gps")),
                    readBeacon(fields.objectOrNull("beacon")),
                    readBeaconId(fields.objectOrNull("otherBeacon")),
                    fields.objects("unlockRecords").stream()
                            .map(DeviceMessageReader::readUnlockRecord)
                            .toList(),
                    readEventSeqs(fields));
        });
    }

    /**
     * 메시지에 실린 사건을 순번 순으로 푼다. 서명이 틀린 사건은 내용을 믿을 수 없어 풀지 않는다.
     *
     * @param eventSeqs 메시지의 서명 대상에 적힌 순번. 실은 사건과 순서가 같다
     */
    List<ReceivedEvent> readEvents(DeviceMessage message, List<Long> eventSeqs) {
        List<SignedValue> events = message.events();
        if (eventSeqs.size() != events.size() || new HashSet<>(eventSeqs).size() != eventSeqs.size()) {
            throw invalid("eventSeqs와 events가 맞지 않습니다");
        }
        List<ReceivedEvent> received = new ArrayList<>();
        for (int i = 0; i < events.size(); i++) {
            long eventSeq = eventSeqs.get(i);
            SignedValue value = events.get(i);
            @Nullable DeviceEvent event = message.key().hasSigned(value) ? readEvent(value, eventSeq) : null;
            received.add(new ReceivedEvent(eventSeq, event, ReceivedVia.LTE));
        }
        received.sort(Comparator.comparingLong(ReceivedEvent::eventSeq));
        return received;
    }

    /** 앱이 전달한 사건을 푼다. */
    DeviceEvent readEvent(SignedValue value) {
        return read(value, fields -> readEvent(fields, readTime(fields)));
    }

    /**
     * 단말 응답을 푼다(API 명세서 1.3 {@code deviceResponse}).
     *
     * <p>rental이 확인해 단말이 원문을 지운 해제 사건은 난수가 없고, 그 뒤 재부팅했으면 경과 시간도 없다. 이미 처리한 사건이라 실행했다는 사실만 읽는다.
     */
    DeviceResponse readResponse(SignedValue value) {
        return read(value, fields -> {
            DeviceResponse.Purpose purpose = DeviceResponse.Purpose.valueOf(fields.text("purpose", CODE));
            String requestId = fields.text("requestId", ID);
            fields.flag("hasSession");
            List<SignedFields> recent = fields.objects("recentEvents");
            List<DeviceEvent> events = new ArrayList<>();
            for (SignedFields event : recent) {
                if (!isErased(event)) {
                    events.add(readEvent(event, readTime(event)));
                }
            }
            return new DeviceResponse(
                    purpose,
                    fields.text("bikeNo", ID),
                    requestId,
                    fields.isAbsent("issueNo") ? null : (int) fields.number("issueNo", 1, Integer.MAX_VALUE),
                    fields.optionalText("deviceNonce", ANY),
                    fields.optionalText("ephemeralPublicKey", ANY),
                    LockState.valueOf(fields.text("lockState", CODE)) == LockState.OPEN,
                    summarize(requestId, recent),
                    events,
                    readTime(fields));
        });
    }

    /** 단말이 서명한 거절을 푼다(R-RNT-05 1번). */
    NotExecutedProof readProof(SignedValue value) {
        return read(value, fields -> {
            fields.requireBase64("deviceNonce", 16, 64);
            return new NotExecutedProof(
                    fields.text("requestId", ID),
                    fields.text("deviceNonce", ANY),
                    fields.text("permitRef", ANY),
                    readTime(fields));
        });
    }

    /** 봉인을 연 묶음에서 단말이 따로 서명한 사건을 꺼낸다. */
    List<SignedValue> readSealedEvents(byte[] opened) {
        return read(
                opened,
                fields -> fields.objects("events").stream()
                        .map(event -> SignedValue.of(event.text("signedPayload", ANY), event.text("signature", ANY)))
                        .toList());
    }

    private DeviceEvent readEvent(SignedValue value, long eventSeq) {
        return read(value, fields -> {
            if (fields.number("eventSeq", 1, Long.MAX_VALUE) != eventSeq) {
                throw new IllegalArgumentException("메시지에 적힌 사건 순번과 다릅니다");
            }
            return readEvent(fields, readTime(fields));
        });
    }

    private static DeviceEvent readEvent(SignedFields fields, DeviceTime time) {
        DeviceEventType type = DeviceEventType.valueOf(fields.text("eventType", CODE));
        SignedFields content = fields.object("content");
        requireContent(type, content);
        content.requireStorable();
        @Nullable String requestId = fields.textOrNull("requestId", ID);
        return new DeviceEvent(
                fields.number("eventSeq", 1, Long.MAX_VALUE),
                type,
                fields.textOrNull("rentalId", ID),
                requestId,
                time,
                content.node().toString(),
                requestId == null || !type.hasRequestId() ? null : readUnlock(type, requestId, content),
                type == DeviceEventType.TEMP_UNLOCK ? UnlockResult.valueOf(content.text("result", CODE)) : null,
                type == DeviceEventType.LOCK_RESULT ? readLock(content) : null);
    }

    private static LockRecord readLock(SignedFields content) {
        List<SignedFields> gps = content.objects("gps");
        if (gps.size() > MAX_LOCK_GPS) {
            throw new IllegalArgumentException("잠금 결과의 GPS가 너무 많습니다");
        }
        return new LockRecord(
                content.flag("isLeverLocked"),
                content.flag("isSessionDiscarded"),
                readBeaconId(content.objectOrNull("beacon")),
                readBeaconId(content.objectOrNull("otherBeacon")),
                gps.stream()
                        .map(fix -> new Fix(readPosition(fix), readHorizontalError(fix)))
                        .toList());
    }

    private static UnlockRecord readUnlock(DeviceEventType type, String requestId, SignedFields content) {
        UnlockResult result = type == DeviceEventType.UNLOCK_RESULT
                ? UnlockResult.valueOf(content.text("result", CODE))
                : UnlockResult.NONE;
        return new UnlockRecord(requestId, true, result, content.text("deviceNonce", ANY));
    }

    private static boolean isErased(SignedFields event) {
        DeviceEventType type = DeviceEventType.valueOf(event.text("eventType", CODE));
        return type.hasRequestId()
                && event.object("content").node().path("deviceNonce").isNull();
    }

    /** 이 요청의 해제 사건을 하나로 모은다. 원문을 지운 사건도 실행한 것으로 센다. */
    private static UnlockRecord summarize(String requestId, List<SignedFields> recent) {
        UnlockRecord summary = new UnlockRecord(requestId, false, UnlockResult.NONE, null);
        for (SignedFields event : recent) {
            DeviceEventType type = DeviceEventType.valueOf(event.text("eventType", CODE));
            if (!type.hasRequestId() || !requestId.equals(event.textOrNull("requestId", ID))) {
                continue;
            }
            SignedFields content = event.object("content");
            @Nullable String nonce = content.textOrNull("deviceNonce", ANY);
            UnlockResult result = type == DeviceEventType.UNLOCK_RESULT
                    ? UnlockResult.valueOf(content.text("result", CODE))
                    : summary.result();
            summary = new UnlockRecord(requestId, true, result, nonce == null ? summary.deviceNonce() : nonce);
        }
        return summary;
    }

    private <T> T read(SignedValue value, Function<SignedFields, T> convert) {
        return read(value.payload(), convert);
    }

    private <T> T read(byte[] payload, Function<SignedFields, T> convert) {
        try {
            return convert.apply(new SignedFields(json.readTree(payload)));
        } catch (JacksonException e) {
            throw invalid("JSON이 아닙니다");
        } catch (IllegalArgumentException e) {
            throw invalid(String.valueOf(e.getMessage()));
        }
    }

    private static BusinessException invalid(String reason) {
        log.info("단말 메시지의 형식이 계약과 다릅니다: {}", reason);
        return new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
    }

    private static void requireBike(SignedFields fields, String bikeNo) {
        if (!bikeNo.equals(fields.text("bikeNo", ID))) {
            throw new IllegalArgumentException("경로와 서명한 자전거 번호가 다릅니다");
        }
    }

    /** 확인 순번을 받은 단말은 원문을 지우므로, 판정에 쓸 항목이 빠진 사건은 저장하기 전에 거절한다. */
    private static void requireContent(DeviceEventType type, SignedFields content) {
        switch (type) {
            case UNLOCK_EXEC -> requireUnlockPermit(content);
            case UNLOCK_RESULT -> {
                requireUnlockPermit(content);
                requireSensorResult(content);
            }
            case TEMP_UNLOCK -> requireSensorResult(content);
            case LOCK_RESULT -> readLock(content);
            case SESSION_END -> SessionEndReason.valueOf(content.text("reason", CODE));
        }
    }

    private static void requireUnlockPermit(SignedFields content) {
        UnlockPurpose.valueOf(content.text("purpose", CODE));
        content.requireBase64("deviceNonce", 16, 64);
    }

    private static void requireSensorResult(SignedFields content) {
        SensorResult.valueOf(content.text("result", CODE));
    }

    private static UnlockRecord readUnlockRecord(SignedFields unlockRecord) {
        return new UnlockRecord(
                unlockRecord.text("requestId", ID),
                unlockRecord.flag("isExecuted"),
                UnlockResult.valueOf(unlockRecord.text("result", CODE)),
                null);
    }

    private static DeviceTime readTime(SignedFields fields) {
        return new DeviceTime(
                fields.number("bootNo", 0, Long.MAX_VALUE), fields.number("elapsedMs", 0, MAX_ELAPSED_MS));
    }

    private static List<Long> readEventSeqs(SignedFields fields) {
        return fields.numbers("eventSeqs", 1, Long.MAX_VALUE);
    }

    private static @Nullable Position readLatestPosition(List<SignedFields> measurements) {
        long latestMs = -1;
        @Nullable Position latest = null;
        for (SignedFields measurement : measurements) {
            Position position = readPosition(measurement);
            long elapsedMs = measurement.number("elapsedMs", 0, MAX_ELAPSED_MS);
            if (elapsedMs > latestMs) {
                latestMs = elapsedMs;
                latest = position;
            }
        }
        return latest;
    }

    private static Position readPosition(SignedFields measurement) {
        readHorizontalError(measurement);
        return new Position(measurement.decimal("latitude", -90, 90), measurement.decimal("longitude", -180, 180));
    }

    private static BigDecimal readHorizontalError(SignedFields measurement) {
        return measurement.decimal("horizontalErrorM", 0, Long.MAX_VALUE);
    }

    private static @Nullable SeenBeacon readBeacon(@Nullable SignedFields beacon) {
        @Nullable BeaconId id = readBeaconId(beacon);
        return beacon == null || id == null ? null : new SeenBeacon(id, readTime(beacon));
    }

    private static @Nullable BeaconId readBeaconId(@Nullable SignedFields beacon) {
        if (beacon == null) {
            return null;
        }
        beacon.number("rssi", -127, 20);
        return new BeaconId(beacon.text("tenantId", TENANT_ID), beacon.text("beaconId", BEACON_ID));
    }

    private enum LockState {
        LOCKED,
        OPEN
    }

    private enum UnlockPurpose {
        RENT,
        TEMP_UNLOCK
    }

    private enum SensorResult {
        OPEN_CONFIRMED,
        SENSOR_ERROR
    }

    private enum SessionEndReason {
        APP_REQUEST
    }
}
