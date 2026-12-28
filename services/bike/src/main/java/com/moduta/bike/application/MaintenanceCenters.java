package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.BikeSnapshots;
import com.moduta.bike.domain.BikeSnapshots.Center;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import com.moduta.common.web.page.CursorCodec;
import java.math.BigDecimal;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class MaintenanceCenters {
    private final JdbcClient jdbc;
    private final BikeSnapshots snapshots;
    private final IdempotentExecutor idem;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    private final DeploymentNames deployment;
    private final Outbox outbox;
    private final CursorCodec cursors;
    private static final EventType<Center> CHANGED = new EventType<>("EV-BIK-02", 1, Center.class);

    public record Position(String name, String id) {}

    private String region() {
        return deployment.tenantId().orElseThrow().value();
    }

    private static void require(boolean ok) {
        if (!ok) throw new BusinessException(BIK_INVALID_REQUEST);
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageResponse<Center> list(@Nullable String status, @Nullable String cursor, int size) {
        require(size >= 1
                && size <= 100
                && (status == null || Set.of("ENABLED", "DISABLED").contains(status)));
        Object[] conditions = {"API-BIK-10", region(), status, size};
        var after = cursors.decode(cursor, Position.class, conditions);
        var ids = jdbc.sql("""
 select center_id from maintenance_center where (?='' or use_status=?) and (center_name,center_id)>(?,?) order by center_name,center_id limit ?
 """)
                .params(
                        Objects.toString(status, ""),
                        Objects.toString(status, ""),
                        after == null ? "" : after.name(),
                        after == null ? "" : after.id(),
                        size + 1)
                .query(String.class)
                .list();
        var result = snapshots.details(ids.stream().limit(size).toList());
        return PageResponse.of(
                result,
                ids.size() > size
                        ? cursors.encode(
                                new Position(
                                        result.getLast().centerName(),
                                        result.getLast().centerId()),
                                conditions)
                        : null,
                size);
    }

    private record Values(
            String centerName, String address, BigDecimal latitude, BigDecimal longitude, String useStatus) {}

    private static String text(JsonNode n, String field, String fallback) {
        if (!n.has(field)) return fallback;
        require(n.path(field).isString() && !n.path(field).asString().isBlank());
        return n.path(field).asString().strip();
    }

    private static BigDecimal number(JsonNode n, String field, BigDecimal fallback, int max) {
        if (!n.has(field)) return fallback;
        var d = n.path(field);
        require(d.isNumber());
        var v = d.decimalValue().stripTrailingZeros();
        require(v.scale() <= 7 && v.abs().compareTo(BigDecimal.valueOf(max)) <= 0);
        return v;
    }

    private static Values parse(JsonNode n, @Nullable Center c) {
        require(n.isObject());
        var keys = Set.of("centerName", "address", "latitude", "longitude");
        if (c == null) require(keys.equals(Set.copyOf(n.propertyNames())));
        else
            require(n.size() > 2
                    && Set.of(
                                    "centerName",
                                    "address",
                                    "latitude",
                                    "longitude",
                                    "useStatus",
                                    "expectedCenterVersion",
                                    "changeReason")
                            .containsAll(n.propertyNames())
                    && n.has("changeReason"));
        String status = text(n, "useStatus", c == null ? "ENABLED" : c.useStatus());
        require(Set.of("ENABLED", "DISABLED").contains(status));
        return new Values(
                text(n, "centerName", c == null ? "" : c.centerName()),
                text(n, "address", c == null ? "" : c.address()),
                number(n, "latitude", c == null ? BigDecimal.ZERO : c.latitude(), 90),
                number(n, "longitude", c == null ? BigDecimal.ZERO : c.longitude(), 180),
                status);
    }

    private Center view(String id, long version, Values v) {
        return new Center(
                id, region(), v.centerName(), v.address(), v.latitude(), v.longitude(), v.useStatus(), version);
    }

    public IdempotentResponse register(IdempotencyKey key, JsonNode body) {
        BikeNumber.requireRequestKey(key.value());
        var v = parse(body, null);
        String actor = key.actor().id();
        return idem.execute("API-BIK-11", key, v, () -> {
            var first = jdbc.sql(
                            "select center_id,center_snapshot=cast(? as jsonb) from center_change where changed_by=? and registration_key=?")
                    .params(json.writeValueAsString(v), actor, key.value())
                    .query((rs, i) -> {
                        if (!rs.getBoolean(2)) throw new BusinessException(BIK_KEY_CONFLICT);
                        return rs.getString(1);
                    })
                    .optional();
            String id = first.orElseGet(() -> numbers.nextUuid().toString());
            var center = view(id, 1, v);
            if (first.isEmpty()) {
                jdbc.sql(
                                "insert into maintenance_center(center_id,center_name,address,latitude,longitude) values(?,?,?,?,?)")
                        .params(id, v.centerName(), v.address(), v.latitude(), v.longitude())
                        .update();
                append(center, v, actor, null, key.value());
            }
            return IdempotentResponse.confirmed(201, ApiResponse.of(center));
        });
    }

    @Transactional
    public Center update(String id, String actor, JsonNode body) {
        var version = body.path("expectedCenterVersion");
        require(version.isIntegralNumber() && version.canConvertToLong() && version.asLong() > 0);
        var current = jdbc.sql("select center_version from maintenance_center where center_id=? for update")
                .param(id)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new BusinessException(BIK_NOT_FOUND));
        if (current != version.asLong()) throw new BusinessException(BIK_CENTER_CONFLICT);
        var old = snapshots.details(List.of(id)).getFirst();
        var v = parse(body, old);
        String reason = text(body, "changeReason", "");
        if (v.centerName().equals(old.centerName())
                && v.address().equals(old.address())
                && v.latitude().compareTo(old.latitude()) == 0
                && v.longitude().compareTo(old.longitude()) == 0
                && v.useStatus().equals(old.useStatus())) return old;
        jdbc.sql(
                        "update maintenance_center set center_name=?,address=?,latitude=?,longitude=?,use_status=?,center_version=center_version+1 where center_id=?")
                .params(v.centerName(), v.address(), v.latitude(), v.longitude(), v.useStatus(), id)
                .update();
        var center = view(id, current + 1, v);
        append(center, v, actor, reason, null);
        return center;
    }

    private void append(Center c, Values values, String actor, @Nullable String reason, @Nullable String key) {
        jdbc.sql("""
 insert into center_change(center_id,center_version,changed_by,change_reason,center_snapshot,registration_key,registration_hash)
 values(:id,:version,:actor,:reason,cast(:snapshot as jsonb),:key,case when cast(:key as text) is not null then encode(sha256(convert_to(:snapshot,'UTF8')),'hex') end)
 """)
                .param("id", c.centerId())
                .param("version", c.centerVersion())
                .param("actor", actor)
                .param("reason", reason)
                .param("snapshot", json.writeValueAsString(values))
                .param("key", key)
                .update();
        outbox.add(OutboxEvent.of(CHANGED, "maintenance-center-changed", c.centerId(), c));
    }
}
