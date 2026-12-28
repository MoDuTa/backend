package com.moduta.simulator.domain.device;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** rental의 확인 순번을 아직 받지 못한 사건(ERD 3.6). */
@Repository
@RequiredArgsConstructor
public class PendingEventRepository {

    private final JdbcClient jdbc;

    public void insert(DeviceEvent event) {
        jdbc.sql("""
                INSERT INTO pending_event
                    (device_id, event_seq, event_type, rental_id, request_id, boot_no, elapsed_ms, signed_body, signature,
                     occurred_at)
                VALUES (:deviceId, :eventSeq, :eventType, :rentalId, :requestId, :bootNo, :elapsedMs, :body, :signature,
                        :occurredAt)
                """)
                .param("deviceId", event.getDeviceId())
                .param("eventSeq", event.getEventSeq())
                .param("eventType", event.getEventType().name())
                .param("rentalId", event.getRentalId())
                .param("requestId", event.getRequestId())
                .param("bootNo", event.getBootNo())
                .param("elapsedMs", event.getElapsedMs())
                .param("body", event.getSigned().getPayload())
                .param("signature", event.getSigned().getSignature())
                .param("occurredAt", event.getOccurredAt())
                .update();
    }

    /** 순번 순으로 읽는다. */
    public List<DeviceEvent> findOldest(String deviceId, int limit) {
        return jdbc.sql("""
                SELECT device_id, event_seq, event_type, rental_id, request_id, boot_no, elapsed_ms, signed_body, signature,
                       occurred_at
                FROM pending_event WHERE device_id = :deviceId
                ORDER BY event_seq
                LIMIT :limit
                """)
                .param("deviceId", deviceId)
                .param("limit", limit)
                .query((rs, row) -> DeviceEvent.builder()
                        .deviceId(rs.getString("device_id"))
                        .eventSeq(rs.getLong("event_seq"))
                        .eventType(DeviceEventType.valueOf(rs.getString("event_type")))
                        .rentalId(rs.getString("rental_id"))
                        .requestId(rs.getString("request_id"))
                        .bootNo(rs.getLong("boot_no"))
                        .elapsedMs(rs.getLong("elapsed_ms"))
                        .signed(new SignedValue(rs.getBytes("signed_body"), rs.getBytes("signature")))
                        .occurredAt(rs.getObject("occurred_at", OffsetDateTime.class))
                        .build())
                .list();
    }

    /** 확인받은 순번까지 지운다. */
    public int deleteUpTo(String deviceId, long ackSeq) {
        return jdbc.sql("DELETE FROM pending_event WHERE device_id = :deviceId AND event_seq <= :ackSeq")
                .param("deviceId", deviceId)
                .param("ackSeq", ackSeq)
                .update();
    }
}
