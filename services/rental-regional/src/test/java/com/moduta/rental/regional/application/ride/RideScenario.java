package com.moduta.rental.regional.application.ride;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTestConfig;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveDeviceEvents;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import com.moduta.rental.regional.application.rent.RentScenario;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** 반납과 임시잠금 해제 시험이 함께 쓰는 단계. 09:00에 S1에서 빌려 10:00이 반납 예정이고, 비콘이 있는 S2에 반납한다. */
@RequiredArgsConstructor
public class RideScenario {

    public static final String RETURN_STATION = "001-S2";
    public static final String BEACON = "001-B017";

    private final RentScenario rents;
    private final ReceiveDeviceEvents receiveDeviceEvents;
    private final ApplyStationChange applyStationChange;
    private final CopyFixture fixture;

    /** 순번 1의 열림으로 확정해 이용 중인 대여. 시작하면서 보낸 이벤트는 지운다. */
    public String ride(TestDevice device) {
        placeReturnStation(1, "OPERATING", BEACON);
        String id = rents.approve(device, USER);
        send(device, rents.opened(1, id, nonce(1)));
        clearEvents();
        return id;
    }

    public void placeReturnStation(long version, String status, String... beaconIds) {
        applyStationChange.execute(CopyTestConfig.station(RETURN_STATION, version, status, beaconIds), false);
    }

    public ReceiveDeviceMessageResult send(TestDevice device, TestEvent... events) {
        return receiveDeviceEvents.execute(device.eventReport(BOOT, rents.elapsed(), events));
    }

    /** 반납 대여소에서 지금 완전히 잠갔고 가까운 위치 세 개를 쟀다. */
    public TestEvent locked(long eventSeq, String id) {
        return rents.locked(eventSeq, id).withContent("gps", gps(3, 37.5665, 8.5));
    }

    /** 비콘을 인식하지 못한 잠금 */
    public TestEvent lockedElsewhere(long eventSeq, String id) {
        return locked(eventSeq, id).withContent("beacon", null);
    }

    public static List<Map<String, Object>> gps(int count, double latitude, double errorM) {
        return Collections.nCopies(
                count, Map.of("latitude", latitude, "longitude", 126.978, "horizontalErrorM", errorM));
    }

    /** 세션 키로 지금 풀었다. */
    public TestEvent unlocked(long eventSeq, String id) {
        return TestEvent.of(eventSeq, "TEMP_UNLOCK", id, null, BOOT, rents.elapsed());
    }

    /** 그 시각에 도난 전환된 대여. 자전거는 미회수가 되고 점검을 지정했다. */
    public void convertToTheft(String id, OffsetDateTime convertedAt, int fee) {
        end(id, "THEFT_CONVERTED", convertedAt, null, fee);
        fixture.jdbc()
                .sql("UPDATE rental SET theft_converted_at = ended_at WHERE rental_id = ?")
                .param(id)
                .update();
        fixture.jdbc().sql("""
                        UPDATE bike_usage SET usage_status = 'UNRECOVERED', unrecovered_reason = 'THEFT', rental_id = NULL,
                            current_station_id = NULL
                        WHERE bike_no = ?
                        """).param(BIKE).update();
        fixture.restrict(BIKE, "UNRECOVERED", id, 1);
    }

    /** 관리자가 그 시각에 S1로 반납 보정한 대여. 자전거는 S1에 대기로 있다. */
    public void endByAdmin(String id, OffsetDateTime endedAt, int fee) {
        end(id, "ADMIN_RETURN", endedAt, CopyTestConfig.STATION, fee);
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = 'IDLE', rental_id = NULL, current_station_id = ?")
                .param(CopyTestConfig.STATION)
                .update();
    }

    private void end(String id, String reason, OffsetDateTime endedAt, @Nullable String stationId, int fee) {
        fixture.jdbc()
                .sql("""
                        UPDATE rental SET status = 'ENDED', end_reason = :reason, ended_at = :endedAt,
                            return_station_id = :stationId, is_late_return = true, fee_revision = 1
                        WHERE rental_id = :id
                        """)
                .param("reason", reason)
                .param("endedAt", endedAt)
                .param("stationId", stationId)
                .param("id", id)
                .update();
        fixture.jdbc()
                .sql("""
                        INSERT INTO rental_fee
                            (rental_id, revision, amount, end_reason, ended_at, return_station_id, confirmed_at)
                        VALUES (?, 1, ?, ?, ?, ?, ?)
                        """)
                .params(Arrays.asList(id, fee, reason, endedAt, stationId, endedAt))
                .update();
        fixture.jdbc()
                .sql("""
                        INSERT INTO rental_end_record
                            (rental_id, started_on, first_recorded_on, first_ended_at, first_end_reason,
                             first_return_station_id, is_first_late_return, is_first_no_charge)
                        VALUES (?, ?, ?, ?, ?, ?, true, false)
                        """)
                .params(Arrays.asList(id, START.toLocalDate(), START.toLocalDate(), endedAt, reason, stationId))
                .update();
    }

    public void clearEvents() {
        fixture.jdbc().sql("DELETE FROM outbox_event").update();
    }

    public Map<String, Object> rental(String id) {
        return fixture.row("SELECT * FROM rental WHERE rental_id = '%s'".formatted(id));
    }

    public Map<String, Object> usage() {
        return fixture.row("SELECT * FROM bike_usage WHERE bike_no = '%s'".formatted(BIKE));
    }

    public List<JsonNode> payloads(String eventType) {
        return OutboxEvents.ofType(fixture.jdbc(), eventType).stream()
                .map(OutboxEvents.Saved::payload)
                .toList();
    }

    /** 보낸 알림을 {@code 종류:사유}로 */
    public List<String> alerts() {
        return payloads("EV-RNT-07").stream()
                .map(payload -> payload.get("alertType").asString())
                .toList();
    }

    public List<String> anomalies() {
        return fixture.texts("SELECT anomaly_type FROM anomaly ORDER BY anomaly_id");
    }

    /** 순번 순으로 {@code 종류:처리}. 처음 열림은 뺀다. */
    public List<String> handlings() {
        return fixture.texts(
                "SELECT event_type || ':' || handling FROM device_event WHERE event_seq > 1 ORDER BY event_seq");
    }

    public List<String> lockResults() {
        return fixture.texts("SELECT concat_ws(':', result, deny_reason) FROM lock_judgement ORDER BY event_seq");
    }
}
