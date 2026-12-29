package com.moduta.bike.domain;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.common.core.error.BusinessException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-BIK-03 연결 변경과 만료 처리는 자전거 행을 잠근 후에만 수행한다. */
@Repository
@RequiredArgsConstructor
public class DeviceBindings {
    private final JdbcClient jdbc;
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    public record Bike(String bikeId, String bikeNo) {}

    public record Slot(
            String bindingId, String keyState, @Nullable OffsetDateTime expiresAt) {}

    public record Incident(String bikeNo, String bindingId, String incidentKind, OffsetDateTime incidentAt) {}

    public record Change(
            String bikeNo,
            String deviceId,
            String devicePublicKey,
            String changeKind,
            @Nullable String changeReason,
            @Nullable String expectedBindingId) {}

    public record Block(String bikeNo, String bindingId, String incidentKind) {}

    // 만료 키가 다른 자전거에서 넘어올 때 교차 잠금을 피하도록 같은 순서로 획득한다.
    public List<Bike> lockOwners(Change request) {
        return lockOwners(request.bikeNo(), request.devicePublicKey());
    }

    public List<Bike> lockOwners(String bikeNo, String publicKey) {
        return jdbc.sql("""
            SELECT bike_id,bike_no FROM bike
            WHERE bike_no=:no OR bike_id IN (
                SELECT bike_id FROM device_binding WHERE key_state IN ('PREVIOUS','HELD')
                AND key_fingerprint=encode(sha256(decode(:key,'base64')),'hex'))
            ORDER BY bike_id FOR UPDATE
            """)
                .param("no", bikeNo)
                .param("key", publicKey)
                .query(Bike.class)
                .list();
    }

    public List<Slot> slots(String id, OffsetDateTime now) {
        return jdbc.sql("""
           SELECT binding_id,key_state,expires_at FROM device_binding
           WHERE bike_id=? AND (key_state='CURRENT' OR (key_state IN ('PREVIOUS','HELD') AND expires_at>?))
           ORDER BY binding_id FOR UPDATE
           """).params(id, now).query(Slot.class).list();
    }

    public void requireAvailable(Change request, String id) {
        requireKey(request.devicePublicKey());
        if (jdbc.sql(
                        "SELECT EXISTS (SELECT FROM device_binding WHERE device_id=? AND key_state='CURRENT' AND bike_id<>?)")
                .params(request.deviceId(), id)
                .query(Boolean.class)
                .single()) throw new BusinessException(BIK_BINDING_CONFLICT);
    }

    public void requireKey(String publicKey) {
        var occupied =
                jdbc.sql("""
            SELECT incident_at IS NOT NULL OR coalesce(revocation_reason IN ('LOST','STOLEN'),false)
              FROM device_binding
             WHERE key_fingerprint=encode(sha256(decode(:key,'base64')),'hex')
               AND (key_state IN ('CURRENT','PREVIOUS','HELD') OR incident_at IS NOT NULL OR revocation_reason IN ('LOST','STOLEN'))
            """).param("key", publicKey).query(Boolean.class).optional();
        if (occupied.isPresent()) throw new BusinessException(occupied.get() ? BIK_KEY_REVOKED : BIK_BINDING_CONFLICT);
    }

    public void insert(Change c, String bindingId, String id, String actor, OffsetDateTime now) {
        int count = jdbc.sql("""
            INSERT INTO device_binding (binding_id,bike_id,device_id,key_fingerprint,public_key,bound_at,change_kind,change_reason,bound_by)
            VALUES (:binding,:bike,:device,encode(sha256(decode(:key,'base64')),'hex'),decode(:key,'base64'),:at,:kind,:reason,:actor)
            ON CONFLICT DO NOTHING
            """)
                .param("binding", bindingId)
                .param("bike", id)
                .param("device", c.deviceId())
                .param("key", c.devicePublicKey())
                .param("at", now)
                .param("kind", c.changeKind())
                .param("reason", c.changeReason())
                .param("actor", actor)
                .update();
        if (count != 1) throw new BusinessException(BIK_BINDING_CONFLICT);
    }

    public void moveToPrevious(String id, OffsetDateTime now) {
        jdbc.sql("""
            UPDATE device_binding SET key_state='PREVIOUS',unbound_at=?,expires_at=?,updated_at=?
            WHERE bike_id=? AND key_state='CURRENT'
            """).params(now, now.plusHours(24), now, id).update();
    }

    public void holdPrevious(String id, String kind, OffsetDateTime now) {
        jdbc.sql("""
            UPDATE device_binding SET key_state='HELD',public_key=NULL,revoked_at=?,revocation_reason=?,updated_at=?
            WHERE bike_id=? AND key_state='PREVIOUS' AND expires_at>?
            """).params(now, "PREV_" + kind, now, id, now).update();
    }

    public void retireCurrent(String id, String kind, OffsetDateTime now) {
        jdbc.sql("""
            UPDATE device_binding SET key_state='RETIRED',public_key=NULL,unbound_at=?,revoked_at=?,revocation_reason=?,updated_at=?
            WHERE bike_id=? AND key_state='CURRENT'
            """).params(now, now, kind, now, id).update();
        holdPrevious(id, kind, now);
    }

    public Optional<Incident> incident(String actor, String requestId) {
        return jdbc.sql("""
            SELECT b.bike_no,d.binding_id,d.incident_kind,d.incident_at FROM device_binding d
            JOIN bike b USING(bike_id) WHERE d.incident_by=? AND d.incident_request_id=?
            """)
                .params(actor, requestId)
                .query((rs, n) -> new Incident(
                        rs.getString(1),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class).withOffsetSameInstant(KST)))
                .optional();
    }

    public void block(Block block, String actor, String requestId, OffsetDateTime now) {
        // HELD는 제외 시각·사유를 유지하고 이번 사고의 근거만 추가한다.
        int updated = jdbc.sql("""
            UPDATE device_binding SET key_state='RETIRED', public_key=NULL, unbound_at=coalesce(unbound_at,:at),
               revoked_at=coalesce(revoked_at,:at),revocation_reason=coalesce(revocation_reason,:kind),
               incident_at=:at,incident_by=:actor,incident_kind=:kind,incident_request_id=:request,updated_at=:at
            WHERE binding_id=:binding AND (key_state='CURRENT' OR (key_state IN ('PREVIOUS','HELD') AND expires_at>:at))
            """)
                .param("at", now)
                .param("kind", block.incidentKind())
                .param("actor", actor)
                .param("request", requestId)
                .param("binding", block.bindingId())
                .update();
        if (updated != 1) throw new BusinessException(BIK_BINDING_CONFLICT);
    }

    public List<String> expiredBikes(OffsetDateTime now) {
        return jdbc.sql("""
            SELECT DISTINCT b.bike_no FROM device_binding d JOIN bike b USING(bike_id)
            WHERE d.key_state IN ('PREVIOUS','HELD') AND d.expires_at<=? ORDER BY b.bike_no
            """).param(now).query(String.class).list();
    }

    public boolean expire(String id, OffsetDateTime now) {
        jdbc.sql("""
            UPDATE device_binding SET key_state='RETIRED',updated_at=?
            WHERE bike_id=? AND key_state='HELD' AND expires_at<=?
            """).params(now, id, now).update();
        return jdbc.sql("""
            UPDATE device_binding SET key_state='RETIRED',public_key=NULL,updated_at=?
            WHERE bike_id=? AND key_state='PREVIOUS' AND expires_at<=?
            """).params(now, id, now).update() > 0;
    }

    public void advance(String bikeNo, OffsetDateTime now) {
        jdbc.sql("UPDATE bike SET bike_version=bike_version+1,updated_at=? WHERE bike_no=?")
                .params(now, bikeNo)
                .update();
    }
}
