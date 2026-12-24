package com.moduta.rental.regional.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.device.DeviceEvent;
import com.moduta.rental.regional.domain.device.DeviceEventType;
import com.moduta.rental.regional.domain.device.DeviceTime;
import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.device.SignedValue;
import com.moduta.rental.regional.domain.device.StatusReport;
import com.moduta.rental.regional.domain.device.StatusReport.BeaconId;
import com.moduta.rental.regional.domain.device.StatusReport.SeenBeacon;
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
    private static final Pattern BEACON_ID = Pattern.compile("\\p{Graph}{1,40}");
    private static final Pattern CODE = Pattern.compile("[A-Z_]{1,30}");
    private static final Pattern TENANT_ID = Pattern.compile("[0-9]{3}");
    /** 한 번 켜진 단말이 넘을 수 없는 시간. 시각 계산이 DB가 담을 수 있는 범위를 벗어나지 않게 한다. */
    private static final long MAX_ELAPSED_MS = Duration.ofDays(3650).toMillis();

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
            // 세션 보유 여부와 해제 실행 기록은 대여 확정·실패 확정(R-RNT-04·05)에 쓴다. 지금은 형식만 본다
            fields.flag("hasSession");
            fields.objects("unlockRecords").forEach(DeviceMessageReader::requireUnlockRecord);
            return new StatusReport(
                    readTime(fields),
                    LockState.valueOf(fields.text("lockState", CODE)) == LockState.OPEN,
                    (int) fields.number("batteryPercent", 0, 100),
                    readLatestPosition(fields.objects("gps")),
                    readBeacon(fields.objectOrNull("beacon")),
                    readBeaconId(fields.objectOrNull("otherBeacon")),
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
            received.add(
                    new ReceivedEvent(eventSeq, message.key().hasSigned(value) ? readEvent(value, eventSeq) : null));
        }
        received.sort(Comparator.comparingLong(ReceivedEvent::eventSeq));
        return received;
    }

    private DeviceEvent readEvent(SignedValue value, long eventSeq) {
        return read(value, fields -> {
            if (fields.number("eventSeq", 1, Long.MAX_VALUE) != eventSeq) {
                throw new IllegalArgumentException("메시지에 적힌 사건 순번과 다릅니다");
            }
            return new DeviceEvent(
                    eventSeq,
                    DeviceEventType.valueOf(fields.text("eventType", CODE)),
                    fields.textOrNull("rentalId", ID),
                    fields.textOrNull("requestId", ID),
                    readTime(fields),
                    fields.object("content").node().toString());
        });
    }

    private <T> T read(SignedValue value, Function<SignedFields, T> convert) {
        try {
            return convert.apply(new SignedFields(json.readTree(value.payload())));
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

    private static void requireUnlockRecord(SignedFields unlockRecord) {
        unlockRecord.text("requestId", ID);
        unlockRecord.flag("isExecuted");
        UnlockResult.valueOf(unlockRecord.text("result", CODE));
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
            Position position =
                    new Position(measurement.decimal("latitude", -90, 90), measurement.decimal("longitude", -180, 180));
            measurement.decimal("horizontalErrorM", 0, Long.MAX_VALUE);
            long elapsedMs = measurement.number("elapsedMs", 0, MAX_ELAPSED_MS);
            if (elapsedMs > latestMs) {
                latestMs = elapsedMs;
                latest = position;
            }
        }
        return latest;
    }

    private static @Nullable SeenBeacon readBeacon(@Nullable SignedFields beacon) {
        @Nullable BeaconId id = readBeaconId(beacon);
        return beacon == null || id == null ? null : new SeenBeacon(id, readTime(beacon));
    }

    private static @Nullable BeaconId readBeaconId(@Nullable SignedFields beacon) {
        return beacon == null
                ? null
                : new BeaconId(beacon.text("tenantId", TENANT_ID), beacon.text("beaconId", BEACON_ID));
    }

    private enum LockState {
        LOCKED,
        OPEN
    }

    private enum UnlockResult {
        OPEN_CONFIRMED,
        SENSOR_ERROR,
        NONE
    }
}
