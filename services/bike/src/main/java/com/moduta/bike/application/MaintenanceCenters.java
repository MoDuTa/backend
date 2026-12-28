package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeSnapshots.Center;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.math.BigDecimal;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-BIK-05 정비센터 입력 검증과 변경 이력 기록 */
@Service
@RequiredArgsConstructor
public class MaintenanceCenters {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final DeploymentNames deployment;
    private final Outbox outbox;
    private static final EventType<Center> CHANGED = new EventType<>("EV-BIK-02", 1, Center.class);

    private String region() {
        return deployment.tenantId().orElseThrow().value();
    }

    static void require(boolean ok) {
        if (!ok) throw new BusinessException(BIK_INVALID_REQUEST);
    }

    record Values(String centerName, String address, BigDecimal latitude, BigDecimal longitude, String useStatus) {}

    static String text(JsonNode n, String field, String fallback) {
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

    Values parse(JsonNode n, @Nullable Center c) {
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

    Center view(String id, long version, Values v) {
        return new Center(
                id, region(), v.centerName(), v.address(), v.latitude(), v.longitude(), v.useStatus(), version);
    }

    String registrationInput(Values v) {
        return json.writeValueAsString(List.of(
                region(),
                "API-BIK-11",
                v.centerName(),
                v.address(),
                v.latitude().setScale(7).toPlainString(),
                v.longitude().setScale(7).toPlainString()));
    }

    void append(Center c, Values values, String actor, @Nullable String reason, @Nullable String key) {
        jdbc.sql("""
 insert into center_change(center_id,center_version,changed_by,change_reason,center_snapshot,registration_key,registration_hash)
 values(:id,:version,:actor,:reason,cast(:snapshot as jsonb),:key,case when cast(:key as text) is not null then encode(sha256(convert_to(:registration,'UTF8')),'hex') end)
 """)
                .param("id", c.centerId())
                .param("version", c.centerVersion())
                .param("actor", actor)
                .param("reason", reason)
                .param("snapshot", json.writeValueAsString(values))
                .param("registration", registrationInput(values))
                .param("key", key)
                .update();
        outbox.add(OutboxEvent.of(CHANGED, "maintenance-center-changed", c.centerId(), c));
    }
}
