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
                    (device_id, event_seq, tenant_id, event_type, rental_id, request_id, boot_no, elapsed_ms, signed_body,
                     signature, occurred_at)
                VALUES (:deviceId, :eventSeq, :tenantId, :eventType, :rentalId, :requestId, :bootNo, :elapsedMs, :body,
                        :signature, :occurredAt)
                """)
                .param("deviceId", event.getDeviceId())
                .param("eventSeq", event.getEventSeq())
                .param("tenantId", event.getTenantId())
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

    /**
     * 그 지자체의 rental에 보낼 사건을 순번 순으로 읽는다.
     *
     * @param tenantId 받을 rental의 지자체. 다른 지자체에서 생긴 사건은 대여 번호와 위치가 들어 있어 읽지 않는다(D-SIM-43)
     */
    public List<DeviceEvent> findOldest(String deviceId, String tenantId, int limit) {
        return jdbc.sql("""
                SELECT device_id, event_seq, tenant_id, event_type, rental_id, request_id, boot_no, elapsed_ms, signed_body,
                       signature, occurred_at
                FROM pending_event WHERE device_id = :deviceId AND tenant_id = :tenantId
                ORDER BY event_seq
                LIMIT :limit
                """)
                .param("deviceId", deviceId)
                .param("tenantId", tenantId)
                .param("limit", limit)
                .query((rs, row) -> DeviceEvent.builder()
                        .deviceId(rs.getString("device_id"))
                        .eventSeq(rs.getLong("event_seq"))
                        .tenantId(rs.getString("tenant_id"))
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

    /**
     * 확인받은 순번까지 지운다.
     *
     * @param tenantId 확인한 rental의 지자체. 다른 지자체에서 생긴 사건은 보내지 않았으므로 지우지 않는다
     */
    public int deleteUpTo(String deviceId, String tenantId, long ackSeq) {
        return jdbc.sql("""
                DELETE FROM pending_event
                WHERE device_id = :deviceId AND tenant_id = :tenantId AND event_seq <= :ackSeq
                """)
                .param("deviceId", deviceId)
                .param("tenantId", tenantId)
                .param("ackSeq", ackSeq)
                .update();
    }
}
