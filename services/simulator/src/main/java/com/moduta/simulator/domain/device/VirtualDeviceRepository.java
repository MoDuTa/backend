package com.moduta.simulator.domain.device;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 가상 단말의 적재, 식별번호 연결, 상태와 사건 순번, 조회(ERD 3.1). 바꾸기 전에 단말 행을 단말 번호 순서로 잠근다. */
@Repository
@RequiredArgsConstructor
public class VirtualDeviceRepository {

    /** 한 문장에 담는 행 수. 11만 행을 한 문장에 담으면 메모리를 많이 쓴다. */
    private static final int CHUNK = 5_000;

    /** 연결할 자전거가 지금 연결과 다른 단말인지. {@code virtual_device d}가 있는 조회에 넣는다. */
    private static final String IS_MOVED = """
                    d.bike_no IS NOT NULL AND d.bike_no IS DISTINCT FROM
                        (SELECT min(b.bike_no) FROM bike_copy b WHERE b.key_fingerprint = d.key_fingerprint)
                    """;

    private final JdbcClient jdbc;

    /** 이미 적재한 공개키 지문만 돌려준다. */
    public List<String> findLoaded(List<String> fingerprints) {
        List<String> loaded = new ArrayList<>();
        for (List<String> chunk : chunks(fingerprints)) {
            loaded.addAll(jdbc.sql("SELECT key_fingerprint FROM virtual_device WHERE key_fingerprint = ANY(:prints)")
                    .param("prints", array(chunk))
                    .query(String.class)
                    .list());
        }
        return loaded;
    }

    /** 가상 단말과 창고 위치를 함께 만든다(F-SIM-01 3단계). */
    public void insertAll(List<LoadedDevice> devices, OffsetDateTime now) {
        for (List<LoadedDevice> chunk : chunks(devices)) {
            String[] ids = chunk.stream().map(LoadedDevice::getDeviceId).toArray(String[]::new);
            jdbc.sql("""
                    INSERT INTO virtual_device
                        (device_id, public_key, key_fingerprint, private_key_enc, enc_key_id, booted_at)
                    SELECT k.device_id, k.public_key, k.key_fingerprint, k.private_key_enc, k.enc_key_id, :now
                    FROM unnest(CAST(:ids AS text[]), CAST(:publicKeys AS bytea[]), CAST(:prints AS text[]),
                                CAST(:privateKeys AS bytea[]), CAST(:keyIds AS text[]))
                        AS k(device_id, public_key, key_fingerprint, private_key_enc, enc_key_id)
                    """)
                    .param("ids", ids)
                    .param(
                            "publicKeys",
                            chunk.stream().map(LoadedDevice::getPublicKey).toArray(byte[][]::new))
                    .param(
                            "prints",
                            chunk.stream().map(LoadedDevice::getKeyFingerprint).toArray(String[]::new))
                    .param(
                            "privateKeys",
                            chunk.stream().map(LoadedDevice::getPrivateKeyEnc).toArray(byte[][]::new))
                    .param(
                            "keyIds",
                            chunk.stream().map(LoadedDevice::getEncKeyId).toArray(String[]::new))
                    .param("now", now)
                    .update();
            jdbc.sql("INSERT INTO virtual_location (device_id) SELECT unnest(CAST(:ids AS text[]))")
                    .param("ids", ids)
                    .update();
        }
    }

    /** 지문이 같은 가상 단말을 잠근다. 같은 단말을 건드리는 다른 자전거의 변경과 차례로 처리된다. */
    public List<String> lockByFingerprints(Collection<String> fingerprints) {
        return jdbc.sql("""
                SELECT device_id FROM virtual_device
                WHERE key_fingerprint = ANY(:prints)
                ORDER BY device_id
                FOR UPDATE
                """)
                .param("prints", array(fingerprints))
                .query(String.class)
                .list();
    }

    /**
     * {@link #unlinkMoved}가 뗄 단말 가운데 이미 도착했는데 예약한 잠금을 아직 하지 않은 것(F-SIM-11 E3).
     *
     * <p>단말 행을 잠근 뒤에 부른다.
     */
    public List<String> findMovedWithArrivedLock(List<String> deviceIds, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT device_id FROM virtual_device d JOIN virtual_location l USING (device_id)
                WHERE device_id = ANY(:ids) AND
                """ + IS_MOVED + " AND " + VirtualLocationRepository.IS_ARRIVED_TO_LOCK)
                .param("ids", array(deviceIds))
                .param("now", now)
                .query(String.class)
                .list();
    }

    /**
     * 연결할 자전거가 지금 연결과 다른 단말에서 식별번호를 뗀다(D-SIM-19). 창고로 되돌리고 그 자전거의 세션·해제 기록·잠금 결과를 지운다. 미전송 사건은 남긴다.
     *
     * <p>단말 행을 잠근 뒤에 부른다.
     *
     * @return 뗀 단말 수
     */
    public int unlinkMoved(List<String> deviceIds) {
        List<String> moved = jdbc.sql("""
                UPDATE virtual_device d
                SET bike_no = NULL, tenant_id = NULL, linked_at = NULL, next_event_send_at = NULL, next_report_at = NULL
                WHERE d.device_id = ANY(:ids) AND
                """ + IS_MOVED + """
                RETURNING d.device_id
                """)
                .param("ids", array(deviceIds))
                .query(String.class)
                .list();
        if (moved.isEmpty()) {
            return 0;
        }
        String[] ids = array(moved);
        for (String table : List.of("device_session", "unlock_attempt", "session_request", "lock_result")) {
            jdbc.sql("DELETE FROM " + table + " WHERE device_id = ANY(:ids)")
                    .param("ids", ids)
                    .update();
        }
        jdbc.sql("""
                UPDATE virtual_location
                SET location_type = 'WAREHOUSE', station_id = NULL, latitude = NULL, longitude = NULL,
                """ + VirtualLocationRepository.CLEAR_MOVE_AND_BEACON + """
                    , stopped_at = NULL
                WHERE device_id = ANY(:ids)
                """)
                .param("ids", ids)
                .update();
        return moved.size();
    }

    /**
     * 연결 대기 단말에 같은 공개키의 자전거를 연결한다. 그런 자전거가 여럿이면 식별번호가 가장 작은 것이다(D-SIM-38).
     *
     * <p>상태 보고가 한꺼번에 몰리지 않게 첫 보고 시각을 10분 안에서 흩어 정한다. 이전 연결 때 보내지 못한 그 지자체의 사건이 남아 있으면 다시 보내게 한다.
     *
     * @return 연결한 단말 수
     */
    public int linkWaiting(List<String> deviceIds, OffsetDateTime now) {
        int linked = 0;
        for (List<String> chunk : chunks(deviceIds)) {
            linked += jdbc.sql("""
                    UPDATE virtual_device d
                    SET bike_no = t.bike_no, tenant_id = left(t.bike_no, 3), linked_at = :now,
                        next_report_at = CAST(:now AS timestamptz) + random() * interval '10 minutes',
                        next_event_send_at = CASE
                            WHEN EXISTS (SELECT 1 FROM pending_event p
                                         WHERE p.device_id = d.device_id AND p.tenant_id = left(t.bike_no, 3))
                            THEN CAST(:now AS timestamptz) END
                    FROM (SELECT w.device_id, min(b.bike_no) AS bike_no
                          FROM virtual_device w JOIN bike_copy b ON b.key_fingerprint = w.key_fingerprint
                          WHERE w.device_id = ANY(:ids) AND w.bike_no IS NULL
                          GROUP BY w.device_id) t
                    WHERE d.device_id = t.device_id AND d.bike_no IS NULL
                    """).param("ids", array(chunk)).param("now", now).update();
        }
        return linked;
    }

    /** 그 자전거에 연결된 가상 단말. 없으면 null(F-SIM-06 E1) */
    public @Nullable String findIdByBikeNo(String bikeNo) {
        return jdbc.sql("SELECT device_id FROM virtual_device WHERE bike_no = :bikeNo")
                .param("bikeNo", bikeNo)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    /** 이 뒤로 잡는 행 잠금을 {@link #releaseLocks}로 놓을 수 있게 표시한다. */
    public void markLocks() {
        jdbc.sql("SAVEPOINT row_locks").update();
    }

    /** {@link #markLocks} 뒤에 잡은 행 잠금을 모두 놓는다. 그 뒤에 바꾼 값도 되돌아가므로 바꾸기 전에만 부른다. */
    public void releaseLocks() {
        jdbc.sql("ROLLBACK TO SAVEPOINT row_locks").update();
    }

    /** 가상 단말을 잠그고 읽는다. 없거나 식별번호를 뗐으면 null이다. 한 단말의 변경은 이 잠금으로 차례가 정해진다. */
    public @Nullable VirtualDevice lockLinked(String deviceId) {
        return findLinked(deviceId, "FOR UPDATE");
    }

    /** 잠그지 않고 읽는다. 없거나 식별번호를 뗐으면 null이다. */
    public @Nullable VirtualDevice findLinked(String deviceId) {
        return findLinked(deviceId, "");
    }

    private @Nullable VirtualDevice findLinked(String deviceId, String lock) {
        return jdbc.sql("""
                SELECT device_id, public_key, private_key_enc, enc_key_id, bike_no, tenant_id, lock_state, boot_no, booted_at,
                       last_event_seq
                FROM virtual_device WHERE device_id = :deviceId AND bike_no IS NOT NULL
                """ + lock)
                .param("deviceId", deviceId)
                .query((rs, row) -> VirtualDevice.builder()
                        .deviceId(rs.getString("device_id"))
                        .publicKey(rs.getBytes("public_key"))
                        .privateKeyEnc(rs.getBytes("private_key_enc"))
                        .encKeyId(rs.getString("enc_key_id"))
                        .bikeNo(rs.getString("bike_no"))
                        .tenantId(rs.getString("tenant_id"))
                        .lockState(LockState.valueOf(rs.getString("lock_state")))
                        .bootNo(rs.getLong("boot_no"))
                        .bootedAt(rs.getObject("booted_at", OffsetDateTime.class))
                        .lastEventSeq(rs.getLong("last_event_seq"))
                        .build())
                .optional()
                .orElse(null);
    }

    /**
     * 식별번호가 연결되지 않은 단말도 잠근다.
     *
     * @return 잠근 뒤에 읽은 자전거. 연결되지 않았으면 null
     */
    public @Nullable String lockAndFindBikeNo(String deviceId) {
        return jdbc.sql("SELECT bike_no FROM virtual_device WHERE device_id = :deviceId FOR UPDATE")
                .param("deviceId", deviceId)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    /** 식별번호가 연결되지 않은 단말도 센다. */
    public int countByIds(Collection<String> deviceIds) {
        return jdbc.sql("SELECT count(*) FROM virtual_device WHERE device_id = ANY(:ids)")
                .param("ids", array(deviceIds))
                .query(Integer.class)
                .single();
    }

    public void open(String deviceId) {
        jdbc.sql("UPDATE virtual_device SET lock_state = 'OPEN' WHERE device_id = :deviceId")
                .param("deviceId", deviceId)
                .update();
    }

    /**
     * 열려 있을 때만 잠근다.
     *
     * @return 이미 잠겨 있으면 0
     */
    public int lockIfOpen(String deviceId) {
        return jdbc.sql(
                        "UPDATE virtual_device SET lock_state = 'LOCKED' WHERE device_id = :deviceId AND lock_state = 'OPEN'")
                .param("deviceId", deviceId)
                .update();
    }

    /**
     * 잠겨 있을 때만 연다.
     *
     * @return 이미 열려 있으면 0
     */
    public int openIfLocked(String deviceId) {
        return jdbc.sql(
                        "UPDATE virtual_device SET lock_state = 'OPEN' WHERE device_id = :deviceId AND lock_state = 'LOCKED'")
                .param("deviceId", deviceId)
                .update();
    }

    /** 부팅 번호를 올리고 경과 시간을 처음부터 센다. */
    public void reboot(String deviceId, OffsetDateTime now) {
        jdbc.sql("UPDATE virtual_device SET boot_no = boot_no + 1, booted_at = :now WHERE device_id = :deviceId")
                .param("now", now)
                .param("deviceId", deviceId)
                .update();
    }

    /**
     * 지금 지자체에 보낼 사건이 있으면 보낼 시각을 당긴다.
     *
     * @return 보낼 사건이 없거나 식별번호가 연결되지 않았으면 0
     */
    public int sendPendingAt(String deviceId, OffsetDateTime sendAt) {
        return jdbc.sql("""
                UPDATE virtual_device d SET next_event_send_at = :sendAt
                WHERE d.device_id = :deviceId
                  AND EXISTS (SELECT 1 FROM pending_event p
                              WHERE p.device_id = d.device_id AND p.tenant_id = d.tenant_id)
                """).param("sendAt", sendAt).param("deviceId", deviceId).update();
    }

    /** 붙인 순번을 올리고, 지금 보낸 것이 확인되지 않았을 때 다시 보낼 시각을 정한다. */
    public void advanceEventSeq(String deviceId, long lastEventSeq, OffsetDateTime nextSendAt) {
        jdbc.sql("""
                UPDATE virtual_device SET last_event_seq = :lastEventSeq, next_event_send_at = :nextSendAt
                WHERE device_id = :deviceId
                """)
                .param("lastEventSeq", lastEventSeq)
                .param("nextSendAt", nextSendAt)
                .param("deviceId", deviceId)
                .update();
    }

    /**
     * 더 큰 확인 순번만 받는다. 붙인 순번보다 크면 붙인 순번까지로 본다.
     *
     * @return 이미 받은 순번이거나 더 작으면 0
     */
    public int acknowledgeIfHigher(String deviceId, long ackSeq) {
        return jdbc.sql("""
                UPDATE virtual_device SET acked_seq = least(CAST(:ackSeq AS bigint), last_event_seq)
                WHERE device_id = :deviceId AND acked_seq < least(CAST(:ackSeq AS bigint), last_event_seq)
                """).param("ackSeq", ackSeq).param("deviceId", deviceId).update();
    }

    /** 지금 지자체에 보낼 사건이 없으면 다시 보낼 시각을 비운다. */
    public void stopSendingIfNothingPending(String deviceId) {
        jdbc.sql("""
                UPDATE virtual_device d SET next_event_send_at = NULL
                WHERE d.device_id = :deviceId
                  AND NOT EXISTS (SELECT 1 FROM pending_event p
                                  WHERE p.device_id = d.device_id AND p.tenant_id = d.tenant_id)
                """).param("deviceId", deviceId).update();
    }

    /**
     * 사건을 다시 보낼 때가 된 단말을 오래된 순서로 집으면서 다음에 보낼 시각을 정한다. 다른 pod가 집고 있는 단말은 건너뛴다.
     *
     * @param now 재전송을 시작한 DB 시각
     * @param tenantIds 배포 설정의 지자체. 철거해 목록에서 뺀 지자체의 단말은 집지 않는다
     * @param nextSendAt {@code now}보다 뒤여야 한 번 도는 동안 같은 단말을 다시 집지 않는다
     */
    public List<String> claimDueForSend(
            Collection<String> tenantIds, OffsetDateTime now, OffsetDateTime nextSendAt, int limit) {
        return jdbc.sql("""
                WITH due AS MATERIALIZED (
                    SELECT device_id FROM virtual_device
                    WHERE next_event_send_at <= :now AND tenant_id = ANY(:tenantIds)
                    ORDER BY next_event_send_at
                    LIMIT :limit
                    FOR UPDATE SKIP LOCKED)
                UPDATE virtual_device d SET next_event_send_at = :nextSendAt
                FROM due WHERE d.device_id = due.device_id
                RETURNING d.device_id
                """)
                .param("tenantIds", array(tenantIds))
                .param("now", now)
                .param("nextSendAt", nextSendAt)
                .param("limit", limit)
                .query(String.class)
                .list();
    }

    /**
     * 상태 보고를 할 때가 된 단말을 오래된 순서로 집으면서 다음 보고 시각을 정한다. 다른 pod가 집고 있는 단말은 건너뛴다.
     *
     * <p>다음 시각은 원래 시각에 10분씩 더해 {@code now}보다 뒤인 첫 시각이다. 꺼져 있어 지나간 보고를 몰아서 하지 않고, 단말마다 흩어 둔 시각도
     * 유지된다(D-SIM-42).
     *
     * @param tenantIds 배포 설정의 지자체. 철거해 목록에서 뺀 지자체의 단말은 집지 않는다
     */
    public List<DueReport> claimDueForReport(Collection<String> tenantIds, OffsetDateTime now, int limit) {
        return jdbc.sql("""
                WITH due AS MATERIALIZED (
                    SELECT device_id FROM virtual_device
                    WHERE next_report_at <= :now AND tenant_id = ANY(:tenantIds)
                    ORDER BY next_report_at
                    LIMIT :limit
                    FOR UPDATE SKIP LOCKED)
                UPDATE virtual_device d
                SET next_report_at = d.next_report_at
                    + (floor(EXTRACT(EPOCH FROM CAST(:now AS timestamptz) - d.next_report_at) / 600) + 1) * interval '10 minutes'
                FROM due WHERE d.device_id = due.device_id
                RETURNING d.device_id, d.bike_no
                """)
                .param("tenantIds", array(tenantIds))
                .param("now", now)
                .param("limit", limit)
                .query((rs, row) -> new DueReport(rs.getString("device_id"), rs.getString("bike_no")))
                .list();
    }

    /** rental이 받은 상태 보고의 시각을 남긴다. 늦게 온 응답이 더 새 시각을 되돌리지 않는다. */
    public void recordReport(String deviceId, OffsetDateTime reportedAt) {
        jdbc.sql("""
                UPDATE virtual_device SET last_report_at = greatest(last_report_at, CAST(:reportedAt AS timestamptz))
                WHERE device_id = :deviceId
                """)
                .param("reportedAt", reportedAt)
                .param("deviceId", deviceId)
                .update();
    }

    /**
     * 이 자산 변경을 반영하면 지금 자전거에서 떼일 단말(F-SIM-11 E3). 잠그지 않고 읽는다.
     *
     * <p>이미 반영한 변경이면 떼지 않으므로 빈 목록이다.
     *
     * @param fingerprint 그 자전거의 새 공개키 지문. 공개키가 비어 왔으면 null
     */
    public List<String> findUnlinking(String bikeNo, @Nullable String fingerprint, long bikeVersion) {
        return jdbc.sql("""
                SELECT d.device_id FROM virtual_device d
                WHERE ((d.bike_no = :bikeNo AND d.key_fingerprint IS DISTINCT FROM CAST(:print AS text))
                       OR (d.key_fingerprint = CAST(:print AS text) AND d.bike_no > :bikeNo))
                  AND NOT EXISTS (SELECT 1 FROM bike_copy b WHERE b.bike_no = :bikeNo AND b.bike_version >= :version)
                ORDER BY d.device_id
                """)
                .param("bikeNo", bikeNo)
                .param("print", fingerprint)
                .param("version", bikeVersion)
                .query(String.class)
                .list();
    }

    /** 놓을 자전거의 가상 단말을 잠근다. 잠그는 사이 바뀐 값은 {@link #findCandidates}로 다시 읽는다. */
    public List<String> lockByBikeNos(Collection<String> bikeNos) {
        return jdbc.sql("""
                SELECT device_id FROM virtual_device
                WHERE bike_no = ANY(:bikeNos)
                ORDER BY device_id
                FOR UPDATE
                """)
                .param("bikeNos", array(bikeNos))
                .query(String.class)
                .list();
    }

    /** 그 지자체에서 창고에 있는 가상 단말을 잠근다. */
    public List<String> lockInWarehouse(String tenantId) {
        return jdbc.sql("""
                SELECT d.device_id
                FROM virtual_device d JOIN virtual_location l ON l.device_id = d.device_id
                WHERE d.tenant_id = :tenantId AND d.bike_no IS NOT NULL AND l.location_type = 'WAREHOUSE'
                ORDER BY d.device_id
                FOR UPDATE OF d
                """).param("tenantId", tenantId).query(String.class).list();
    }

    /**
     * 잠근 단말의 지금 상태. 자전거 식별번호 순서다. 잠그는 사이 식별번호가 떨어진 단말은 빠진다.
     *
     * @param isWarehouseOnly 창고에 있는 단말만 읽을지
     */
    public List<PlacementCandidate> findCandidates(List<String> deviceIds, boolean isWarehouseOnly) {
        return jdbc.sql("""
                SELECT d.device_id, d.bike_no,
                       d.lock_state = 'LOCKED'
                           AND NOT EXISTS (SELECT 1 FROM device_session s WHERE s.device_id = d.device_id) AS is_placeable
                FROM virtual_device d JOIN virtual_location l ON l.device_id = d.device_id
                WHERE d.device_id = ANY(:ids) AND d.bike_no IS NOT NULL
                  AND (NOT :isWarehouseOnly OR l.location_type = 'WAREHOUSE')
                ORDER BY d.bike_no
                """)
                .param("ids", array(deviceIds))
                .param("isWarehouseOnly", isWarehouseOnly)
                .query((rs, row) -> new PlacementCandidate(
                        rs.getString("device_id"), rs.getString("bike_no"), rs.getBoolean("is_placeable")))
                .list();
    }

    /**
     * 식별번호가 연결된 가상 단말을 자전거 식별번호 순서로 읽는다(API-SIM-07). null인 조건은 보지 않는다. 도착 시각이 지난 단말은 아직 확정하지 않았어도 도착한 곳으로
     * 읽는다.
     */
    public List<DeviceStatus> findStatuses(
            @Nullable String tenantId,
            @Nullable String bikeNo,
            @Nullable String stationId,
            @Nullable String afterBikeNo,
            int limit,
            OffsetDateTime now) {
        return jdbc.sql("""
                SELECT d.device_id, d.bike_no, d.tenant_id, %s AS location_type, %s AS station_id,
                       CAST(%s AS double precision) AS latitude,
                       CAST(%s AS double precision) AS longitude,
                       d.lock_state, d.acked_seq, d.last_report_at, d.key_fingerprint,
                       EXISTS (SELECT 1 FROM device_session s
                               WHERE s.device_id = d.device_id AND s.session_key_enc IS NOT NULL) AS has_session,
                       (SELECT count(*) FROM pending_event p WHERE p.device_id = d.device_id) AS pending_event_count
                FROM virtual_device d
                JOIN virtual_location l ON l.device_id = d.device_id
                LEFT JOIN station_copy s ON s.station_id = l.station_id
                WHERE d.bike_no IS NOT NULL
                  AND (CAST(:tenantId AS text) IS NULL OR d.tenant_id = :tenantId)
                  AND (CAST(:bikeNo AS text) IS NULL OR d.bike_no = :bikeNo)
                  AND (CAST(:stationId AS text) IS NULL OR %s = :stationId)
                  AND (CAST(:after AS text) IS NULL OR d.bike_no > :after)
                ORDER BY d.bike_no
                LIMIT :limit
                """.formatted(
                                VirtualLocationRepository.LOCATION_TYPE_NOW,
                                VirtualLocationRepository.STATION_ID_NOW,
                                VirtualLocationRepository.LATITUDE_NOW,
                                VirtualLocationRepository.LONGITUDE_NOW,
                                VirtualLocationRepository.STATION_ID_NOW))
                .param("tenantId", tenantId)
                .param("bikeNo", bikeNo)
                .param("stationId", stationId)
                .param("after", afterBikeNo)
                .param("limit", limit)
                .param("now", now)
                .query((rs, row) -> new DeviceStatus(
                        rs.getString("device_id"),
                        rs.getString("bike_no"),
                        rs.getString("tenant_id"),
                        rs.getString("location_type"),
                        rs.getString("station_id"),
                        rs.getObject("latitude", Double.class),
                        rs.getObject("longitude", Double.class),
                        rs.getString("lock_state"),
                        rs.getBoolean("has_session"),
                        rs.getInt("pending_event_count"),
                        rs.getLong("acked_seq"),
                        rs.getObject("last_report_at", OffsetDateTime.class),
                        rs.getString("key_fingerprint")))
                .list();
    }

    public int countWaiting() {
        return jdbc.sql("SELECT count(*) FROM virtual_device WHERE bike_no IS NULL")
                .query(Integer.class)
                .single();
    }

    /** 식별번호를 뗄 때 보내지 못하고 남은 사건 수(F-SIM-11 E3) */
    public int countWaitingPendingEvents() {
        return jdbc.sql("""
                SELECT count(*) FROM pending_event p JOIN virtual_device d ON d.device_id = p.device_id
                WHERE d.bike_no IS NULL
                """).query(Integer.class).single();
    }

    public int countLinked() {
        return jdbc.sql("SELECT count(*) FROM virtual_device WHERE bike_no IS NOT NULL")
                .query(Integer.class)
                .single();
    }

    private static String[] array(Collection<String> values) {
        return values.toArray(String[]::new);
    }

    private static <T> List<List<T>> chunks(List<T> values) {
        List<List<T>> chunks = new ArrayList<>();
        for (int from = 0; from < values.size(); from += CHUNK) {
            chunks.add(values.subList(from, Math.min(values.size(), from + CHUNK)));
        }
        return chunks;
    }
}
