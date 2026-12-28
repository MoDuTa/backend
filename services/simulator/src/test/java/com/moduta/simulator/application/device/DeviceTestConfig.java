package com.moduta.simulator.application.device;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.simulator.application.device.dto.LoadDeviceKeysCommand;
import com.moduta.simulator.application.device.dto.LoadDeviceKeysResult;
import com.moduta.simulator.domain.copy.BikeSnapshot;
import com.moduta.simulator.domain.copy.StationSnapshot;
import com.moduta.simulator.domain.device.TestKeys;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** 가상 단말 시험이 함께 쓰는 시계와 자료 */
@TestConfiguration(proxyBeanMethods = false)
public class DeviceTestConfig {

    public static final OffsetDateTime START = OffsetDateTime.parse("2026-12-24T09:00:00+09:00");
    public static final String ROOT = "root-1";

    @Bean
    @Primary
    MovableClock movableClock() {
        return MovableClock.at("2026-12-24T09:00:00");
    }

    @Bean
    DeviceFixture deviceFixture(
            JdbcClient jdbc, LoadDeviceKeys loadKeys, ApplyBikeChange bikeChange, ApplyStationChange stationChange) {
        return new DeviceFixture(jdbc, loadKeys, bikeChange, stationChange);
    }

    @Bean
    AppFixture appFixture(
            DeviceFixture devices,
            ReplaceServerKeys serverKeys,
            FindCandidates find,
            RespondToPermitToken respond,
            UnlockWithPermit unlock,
            HandleSessionRequest handle) {
        return new AppFixture(devices, serverKeys, find, respond, unlock, handle);
    }

    @Bean
    HeldRows heldRows(JdbcClient jdbc, TransactionTemplate transaction) {
        return new HeldRows(jdbc, transaction);
    }

    public record DeviceFixture(
            JdbcClient jdbc, LoadDeviceKeys loadKeys, ApplyBikeChange bikeChange, ApplyStationChange stationChange) {

        public LoadDeviceKeysResult load(TestKeys... keys) {
            return loadKeys.execute(LoadDeviceKeysCommand.builder()
                    .operatorId(ROOT)
                    .file(TestKeys.file(keys))
                    .build());
        }

        /** 키를 적재하고 자전거에 연결한 가상 단말을 만든다. */
        public String linked(String bikeNo) {
            TestKeys keys = TestKeys.create();
            load(keys);
            changeBike(bikeNo, 1, keys);
            return deviceOf(keys);
        }

        public void changeBike(String bikeNo, long version, @Nullable TestKeys keys) {
            bikeChange.execute(bike(bikeNo, version, keys));
        }

        public static BikeSnapshot bike(String bikeNo, long version, @Nullable TestKeys keys) {
            return BikeSnapshot.of(bikeNo, bikeNo.substring(0, 3), keys == null ? null : keys.publicKey(), version);
        }

        public void changeStation(String stationId, long version, int capacity, String status, String... beaconIds) {
            stationChange.execute(station(stationId, version, capacity, status, beaconIds));
        }

        /** 대여소의 좌표를 바꾼다. */
        public void relocateStation(String stationId, long version, double latitude, double longitude) {
            stationChange.execute(StationSnapshot.of(
                    stationId, stationId.substring(0, 3), latitude, longitude, "OPERATING", 5, version, List.of()));
        }

        public static StationSnapshot station(
                String stationId, long version, int capacity, String status, String... beaconIds) {
            return StationSnapshot.of(
                    stationId,
                    stationId.substring(0, 3),
                    37.5665,
                    126.978,
                    status,
                    capacity,
                    version,
                    List.of(beaconIds));
        }

        public String deviceOf(TestKeys keys) {
            return jdbc.sql("SELECT device_id FROM virtual_device WHERE key_fingerprint = ?")
                    .param(keys.fingerprint())
                    .query(String.class)
                    .single();
        }

        /** 그 키의 단말에 연결된 자전거. 연결 대기면 null */
        public @Nullable String bikeOf(TestKeys keys) {
            return (String) device(deviceOf(keys)).get("bike_no");
        }

        public Map<String, Object> device(String deviceId) {
            return row("virtual_device", deviceId);
        }

        public Map<String, Object> location(String deviceId) {
            return row("virtual_location", deviceId);
        }

        private Map<String, Object> row(String table, String deviceId) {
            return jdbc.sql("SELECT * FROM " + table + " WHERE device_id = ?")
                    .param(deviceId)
                    .query()
                    .singleRow();
        }

        /** 대여 중인 단말을 흉내 낸다. */
        public void open(String deviceId) {
            jdbc.sql("UPDATE virtual_device SET lock_state = 'OPEN' WHERE device_id = ?")
                    .param(deviceId)
                    .update();
        }

        public void addSession(String deviceId, boolean hasKey) {
            jdbc.sql("""
                    INSERT INTO device_session
                        (device_id, rental_id, session_key_enc, valid_seconds, received_at, expires_at, request_id)
                    VALUES (:id, 'R1', :key, 60, :now, :now + interval '1 minute', 'Q1')
                    """)
                    .param("id", deviceId)
                    .param("key", hasKey ? new byte[60] : null)
                    .param("now", START)
                    .update();
        }

        /** 만료 시각을 정한 세션. {@code START}에 받은 것으로 둔다. */
        public void addSession(String deviceId, String rentalId, boolean hasKey, OffsetDateTime expiresAt) {
            jdbc.sql("""
                    INSERT INTO device_session
                        (device_id, rental_id, session_key_enc, valid_seconds, received_at, expires_at, request_id)
                    VALUES (:id, :rentalId, :key, :seconds, :start, :expiresAt, 'Q1')
                    """)
                    .param("id", deviceId)
                    .param("rentalId", rentalId)
                    .param("key", hasKey ? new byte[60] : null)
                    .param("seconds", Duration.between(START, expiresAt).toSeconds())
                    .param("start", START)
                    .param("expiresAt", expiresAt)
                    .update();
        }

        /** 실행한 임시잠금 해제 요청의 기록 */
        public void addSessionRequest(String deviceId, String rentalId, OffsetDateTime executedAt) {
            jdbc.sql("""
                    INSERT INTO session_request
                        (device_id, rental_id, proof_nonce, request_type, proof_tag, evidence_body, evidence_signature,
                         executed_at)
                    VALUES (:id, :rentalId, :nonce, 'TEMP_UNLOCK', :tag, '\\x01', :signature, :executedAt)
                    """)
                    .param("id", deviceId)
                    .param("rentalId", rentalId)
                    .param("nonce", new byte[16])
                    .param("tag", new byte[32])
                    .param("signature", new byte[64])
                    .param("executedAt", executedAt)
                    .update();
        }

        public void addPendingEvent(String deviceId) {
            jdbc.sql("""
                    INSERT INTO pending_event
                        (device_id, event_seq, tenant_id, event_type, rental_id, boot_no, elapsed_ms, signed_body, signature,
                         occurred_at)
                    SELECT device_id, 1, tenant_id, 'SESSION_END', 'R1', 1, 0, '\\x01', ?, now()
                    FROM virtual_device WHERE device_id = ?
                    """).param(new byte[64]).param(deviceId).update();
        }

        public void turnOn(String targetType, String targetId, String anomalyType) {
            jdbc.sql("""
                    INSERT INTO anomaly_setting (target_type, target_id, anomaly_type, turned_on_at, turned_on_by)
                    VALUES (?, ?, ?, ?, 'root-1')
                    """)
                    .param(targetType)
                    .param(targetId)
                    .param(anomalyType)
                    .param(START)
                    .update();
        }

        /** 출발 (37.0, 127.0)에서 도착 (38.0, 128.0)으로 {@code START}부터 10분 동안 움직이게 한다. */
        public void startMoving(String deviceId) {
            jdbc.sql("""
                    UPDATE virtual_location
                    SET location_type = 'MOVING', station_id = NULL, latitude = NULL, longitude = NULL, stopped_at = NULL,
                        move_from_latitude = 37, move_from_longitude = 127, move_to_type = 'POINT',
                        move_to_latitude = 38, move_to_longitude = 128,
                        move_started_at = :start, move_arrive_at = :start + interval '10 minutes', is_lock_on_arrival = true
                    WHERE device_id = :id
                    """).param("start", START).param("id", deviceId).update();
        }

        public int count(String table) {
            return jdbc.sql("SELECT count(*) FROM " + table)
                    .query(Integer.class)
                    .single();
        }

        /** 남긴 조작 기록. 오래된 것부터다. */
        public List<Map<String, Object>> actions(String actionType) {
            return jdbc.sql("""
                    SELECT operator_id, target_type, target_id, bike_no, detail::text AS detail
                    FROM console_action WHERE action_type = ? ORDER BY action_id
                    """).param(actionType).query().listOfRows();
        }
    }
}
