package com.moduta.bike.domain;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-BIK-02 자전거별 운영 상태, 사유 및 현재 연결 정보 조회. */
@Repository
@RequiredArgsConstructor
public class BikeReadRepository {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String FILTERS = """
            FROM bike b
           WHERE (CAST(:status AS text) IS NULL OR b.operation_status = :status)
             AND (CAST(:type AS text) IS NULL OR b.bike_type = :type)
             AND (CAST(:number AS text) IS NULL OR strpos(b.bike_no, :number) > 0)
             AND (CAST(:reason AS text) IS NULL OR EXISTS
                  (SELECT 1 FROM bike_reason r WHERE r.bike_id = b.bike_id
                   AND r.reason_state = 'ACTIVE' AND r.reason_type = :reason))
            """;

    public record Filters(
            @Nullable String status,
            @Nullable String type,
            @Nullable String number,
            @Nullable String reason) {}

    public record BikeRow(String bikeId, String bikeNo, BikeType bikeType, String operationStatus) {}

    public record Counts(long active, long inspection, long deviceCheck) {}

    public record Reason(String reasonType, @Nullable String basisId, OffsetDateTime assignedAt) {}

    public record Binding(
            String bindingId,
            @Nullable String deviceId,
            OffsetDateTime boundAt,
            String keyState,
            @Nullable OffsetDateTime expiresAt) {}

    private final JdbcClient jdbc;

    public List<BikeRow> list(Filters f, @Nullable String after, int limit) {
        return filtered(
                        "SELECT b.bike_id, b.bike_no, b.bike_type, b.operation_status " + FILTERS
                                + " AND b.bike_no > :after ORDER BY b.bike_no LIMIT :limit",
                        f)
                .param("after", after == null ? "" : after)
                .param("limit", limit)
                .query(BikeReadRepository::bike)
                .list();
    }

    public Counts counts(Filters f) {
        return filtered("""
                 SELECT count(*) FILTER (WHERE b.operation_status = 'ACTIVE'),
                        count(*) FILTER (WHERE b.operation_status = 'INSPECTION'),
                        count(*) FILTER (WHERE b.operation_status = 'DEVICE_CHECK')
                 """ + FILTERS, f)
                .query((rs, n) -> new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3)))
                .single();
    }

    public Optional<BikeRow> find(String ref) {
        return jdbc.sql("""
                SELECT bike_id, bike_no, bike_type, operation_status FROM bike
                 WHERE bike_id = :ref OR bike_no = :ref
                """).param("ref", ref).query(BikeReadRepository::bike).optional();
    }

    public Map<String, List<Reason>> reasons(List<String> bikeIds) {
        if (bikeIds.isEmpty()) return Map.of();
        return jdbc.sql("""
                SELECT bike_id, reason_type, basis_id, assigned_at
                  FROM bike_reason WHERE bike_id IN (:ids) AND reason_state = 'ACTIVE'
                 ORDER BY bike_id, reason_type, basis_id
                """).param("ids", bikeIds).query(rs -> {
            Map<String, List<Reason>> rows = new HashMap<>();
            while (rs.next()) {
                rows.computeIfAbsent(rs.getString(1), key -> new ArrayList<>())
                        .add(new Reason(
                                rs.getString(2),
                                rs.getString(3),
                                rs.getObject(4, OffsetDateTime.class).withOffsetSameInstant(KST)));
            }
            return rows;
        });
    }

    public List<Binding> bindings(String bikeId, Instant now) {
        return jdbc.sql("""
                SELECT binding_id, device_id, bound_at, key_state, expires_at
                  FROM device_binding
                 WHERE bike_id = :id AND (key_state = 'CURRENT'
                    OR (key_state IN ('PREVIOUS','HELD') AND expires_at > :at))
                 ORDER BY bound_at DESC, binding_id DESC
                """)
                .param("id", bikeId)
                .param("at", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                .query((rs, n) -> {
                    OffsetDateTime expiresAt = rs.getObject("expires_at", OffsetDateTime.class);
                    return new Binding(
                            rs.getString("binding_id"),
                            rs.getString("device_id"),
                            rs.getObject("bound_at", OffsetDateTime.class).withOffsetSameInstant(KST),
                            rs.getString("key_state"),
                            expiresAt == null ? null : expiresAt.withOffsetSameInstant(KST));
                })
                .list();
    }

    private JdbcClient.StatementSpec filtered(String sql, Filters f) {
        return jdbc.sql(sql)
                .param("status", f.status())
                .param("type", f.type())
                .param("number", f.number())
                .param("reason", f.reason());
    }

    private static BikeRow bike(ResultSet rs, int row) throws SQLException {
        return new BikeRow(rs.getString(1), rs.getString(2), BikeType.valueOf(rs.getString(3)), rs.getString(4));
    }
}
