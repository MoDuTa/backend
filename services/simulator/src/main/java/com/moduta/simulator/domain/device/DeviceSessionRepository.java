package com.moduta.simulator.domain.device;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 가상 단말의 대여 세션(ERD 3.3). 단말 행을 잠근 뒤에 바꾼다. */
@Repository
@RequiredArgsConstructor
public class DeviceSessionRepository {

    private final JdbcClient jdbc;

    public @Nullable DeviceSession find(String deviceId) {
        return jdbc.sql("""
                SELECT device_id, rental_id, request_id, session_key_enc, valid_seconds, received_at, expires_at
                FROM device_session WHERE device_id = :deviceId
                """)
                .param("deviceId", deviceId)
                .query((rs, row) -> DeviceSession.builder()
                        .deviceId(rs.getString("device_id"))
                        .rentalId(rs.getString("rental_id"))
                        .requestId(rs.getString("request_id"))
                        .sessionKeyEnc(rs.getBytes("session_key_enc"))
                        .validSeconds(rs.getInt("valid_seconds"))
                        .receivedAt(rs.getObject("received_at", OffsetDateTime.class))
                        .expiresAt(rs.getObject("expires_at", OffsetDateTime.class))
                        .build())
                .optional()
                .orElse(null);
    }

    /** 이전 세션을 버리고 새 세션으로 바꾼다. */
    public void replace(DeviceSession session) {
        jdbc.sql("""
                INSERT INTO device_session
                    (device_id, rental_id, request_id, session_key_enc, valid_seconds, received_at, expires_at)
                VALUES (:deviceId, :rentalId, :requestId, :key, :validSeconds, :receivedAt, :expiresAt)
                ON CONFLICT (device_id) DO UPDATE
                SET rental_id = EXCLUDED.rental_id, request_id = EXCLUDED.request_id,
                    session_key_enc = EXCLUDED.session_key_enc, valid_seconds = EXCLUDED.valid_seconds,
                    received_at = EXCLUDED.received_at, expires_at = EXCLUDED.expires_at
                """)
                .param("deviceId", session.getDeviceId())
                .param("rentalId", session.getRentalId())
                .param("requestId", session.getRequestId())
                .param("key", session.getSessionKeyEnc())
                .param("validSeconds", session.getValidSeconds())
                .param("receivedAt", session.getReceivedAt())
                .param("expiresAt", session.getExpiresAt())
                .update();
    }

    /** 세션 키만 버린다. 대여 번호는 남아 잠금 결과에 담긴다(D-RNT-89). */
    public void discardKey(String deviceId) {
        jdbc.sql("UPDATE device_session SET session_key_enc = NULL WHERE device_id = :deviceId")
                .param("deviceId", deviceId)
                .update();
    }

    public void delete(String deviceId) {
        jdbc.sql("DELETE FROM device_session WHERE device_id = :deviceId")
                .param("deviceId", deviceId)
                .update();
    }
}
