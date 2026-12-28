package com.moduta.simulator.domain.device;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 가상 단말의 마지막 잠금 결과(ERD 3.7). */
@Repository
@RequiredArgsConstructor
public class LockResultRepository {

    private final JdbcClient jdbc;

    /** 이전 잠금 결과와 GPS 목록을 버리고 새로 남긴다. 이전 세션의 확인용 키도 함께 사라진다(D-SIM-18). */
    public void replace(NewLockResult result) {
        DeviceEvent event = result.getEvent();
        SeenBeacon own = result.getBeacons().own();
        SeenBeacon other = result.getBeacons().other();
        jdbc.sql("""
                INSERT INTO lock_result
                    (device_id, event_seq, locked_at, is_fully_locked, rental_id, own_beacon_id, other_beacon_tenant_id,
                     other_beacon_id, signed_body, signature, verify_key_enc)
                VALUES (:deviceId, :eventSeq, :lockedAt, :isFullyLocked, :rentalId, :ownBeaconId, :otherTenantId,
                        :otherBeaconId, :body, :signature, :verifyKey)
                ON CONFLICT (device_id) DO UPDATE
                SET event_seq = EXCLUDED.event_seq, locked_at = EXCLUDED.locked_at,
                    is_fully_locked = EXCLUDED.is_fully_locked, rental_id = EXCLUDED.rental_id,
                    own_beacon_id = EXCLUDED.own_beacon_id, other_beacon_tenant_id = EXCLUDED.other_beacon_tenant_id,
                    other_beacon_id = EXCLUDED.other_beacon_id, signed_body = EXCLUDED.signed_body,
                    signature = EXCLUDED.signature, verify_key_enc = EXCLUDED.verify_key_enc
                """)
                .param("deviceId", event.getDeviceId())
                .param("eventSeq", event.getEventSeq())
                .param("lockedAt", event.getOccurredAt())
                .param("isFullyLocked", result.isFullyLocked())
                .param("rentalId", event.getRentalId())
                .param("ownBeaconId", own == null ? null : own.beaconId())
                .param("otherTenantId", other == null ? null : other.tenantId())
                .param("otherBeaconId", other == null ? null : other.beaconId())
                .param("body", event.getSigned().getPayload())
                .param("signature", event.getSigned().getSignature())
                .param("verifyKey", result.getVerifyKeyEnc())
                .update();
        jdbc.sql("DELETE FROM lock_gps_point WHERE device_id = :deviceId")
                .param("deviceId", event.getDeviceId())
                .update();
        int pointSeq = 0;
        for (GpsPoint point : result.getGps()) {
            pointSeq++;
            jdbc.sql("""
                    INSERT INTO lock_gps_point (device_id, point_seq, latitude, longitude, h_accuracy_m, measured_at)
                    VALUES (:deviceId, :pointSeq, :latitude, :longitude, :errorM, :measuredAt)
                    """)
                    .param("deviceId", event.getDeviceId())
                    .param("pointSeq", pointSeq)
                    .param("latitude", point.latitude())
                    .param("longitude", point.longitude())
                    .param("errorM", point.horizontalErrorM())
                    .param("measuredAt", point.measuredAt())
                    .update();
        }
    }

    public @Nullable LockResult find(String deviceId) {
        return jdbc.sql("""
                SELECT rental_id, verify_key_enc, signed_body, signature FROM lock_result WHERE device_id = :deviceId
                """)
                .param("deviceId", deviceId)
                .query((rs, row) -> new LockResult(
                        rs.getString("rental_id"),
                        rs.getBytes("verify_key_enc"),
                        new SignedValue(rs.getBytes("signed_body"), rs.getBytes("signature"))))
                .optional()
                .orElse(null);
    }
}
