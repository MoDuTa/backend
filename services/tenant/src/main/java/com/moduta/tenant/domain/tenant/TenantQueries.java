package com.moduta.tenant.domain.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.response.PageSlice;
import java.math.BigDecimal;
import java.sql.*;
import java.time.Instant;
import java.util.List;
import lombok.*;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-TNT-08 지자체 목록·상세, F-TNT-10 선택·지도 목록, F-TNT-14 최신 상태 확인, F-TNT-15 기본 정보 조회 */
@Repository
@RequiredArgsConstructor
public class TenantQueries {
    private final JdbcClient jdbc;

    @Builder
    public record Search(
            @Nullable String operationStatus,
            @Nullable Boolean hasPendingRequest,
            @Nullable String keyword,
            String after,
            int size) {}

    public record Info(String tenantId, String tenantName, long infoChangeNo) {}

    public record Bounds(
            BigDecimal southLatitude, BigDecimal westLongitude, BigDecimal northLatitude, BigDecimal eastLongitude) {}

    public record Option(String tenantId, String tenantName, Bounds mapBounds, boolean returnOnly) {}

    @Builder
    public record Summary(
            String tenantId,
            String tenantName,
            String officialCode,
            Instant registeredAt,
            String operationStatus,
            String deploymentStatus,
            String masterIssuanceStatus,
            boolean hasPendingRequest,
            boolean cleanupCompleted) {}

    public PageSlice<Summary, String> summaries(Search c) {
        try {
            var rows = jdbc.sql("""
                    SELECT t.*,a.request_id IS NOT NULL AS pending FROM tenant t
                    LEFT JOIN activation_request a ON a.tenant_id=t.tenant_id AND a.status='PENDING'
                    WHERE t.tenant_id>:after AND (CAST(:status AS varchar) IS NULL OR t.operation_status=:status)
                    AND (CAST(:pending AS boolean) IS NULL OR (a.request_id IS NOT NULL)=:pending)
                    AND (CAST(:keyword AS text) IS NULL OR strpos(t.tenant_name,:keyword)>0
                    OR strpos(t.tenant_id,:keyword)>0 OR strpos(t.official_code,:keyword)>0)
                    ORDER BY t.tenant_id LIMIT :count
                    """)
                    .param("after", c.after())
                    .param("status", c.operationStatus())
                    .param("pending", c.hasPendingRequest())
                    .param("keyword", c.keyword())
                    .param("count", c.size() + 1)
                    .query((r, n) -> Summary.builder()
                            .tenantId(r.getString("tenant_id"))
                            .tenantName(r.getString("tenant_name"))
                            .officialCode(r.getString("official_code"))
                            .registeredAt(r.getTimestamp("created_at").toInstant())
                            .operationStatus(r.getString("operation_status"))
                            .deploymentStatus(r.getString("deployment_status"))
                            .masterIssuanceStatus(r.getString("master_issuance_status"))
                            .hasPendingRequest(r.getBoolean("pending"))
                            .cleanupCompleted(r.getTimestamp("cleanup_completed_at") != null)
                            .build())
                    .list();
            return PageSlice.of(rows, c.size(), Summary::tenantId);
        } catch (DataAccessException ex) {
            throw TNT_SOURCE_UNAVAILABLE.failure();
        }
    }

    public List<String> tenantIds() {
        return jdbc.sql("SELECT tenant_id FROM tenant ORDER BY tenant_id")
                .query(String.class)
                .list();
    }

    public List<Option> options(boolean map) {
        try {
            return jdbc.sql("""
                    SELECT tenant_id,tenant_name,south_latitude,north_latitude,west_longitude,east_longitude,is_selectable
                    FROM tenant_visibility WHERE is_selectable OR (? AND is_visible)
                    ORDER BY tenant_name,tenant_id
                    """)
                    .param(map)
                    .query((r, n) -> new Option(
                            r.getString("tenant_id"),
                            r.getString("tenant_name"),
                            new Bounds(
                                    r.getBigDecimal("south_latitude"),
                                    r.getBigDecimal("west_longitude"),
                                    r.getBigDecimal("north_latitude"),
                                    r.getBigDecimal("east_longitude")),
                            !r.getBoolean("is_selectable")))
                    .list();
        } catch (DataAccessException ex) {
            throw TNT_SOURCE_UNAVAILABLE.failure();
        }
    }

    public List<Info> information(@Nullable String stationTenant) {
        try {
            var rows = jdbc.sql("""
                    SELECT t.tenant_id,t.tenant_name,t.info_change_no FROM tenant t
                    WHERE (?::varchar IS NULL OR (t.tenant_id=? AND NOT EXISTS
                    (SELECT 1 FROM infrastructure_job j WHERE j.tenant_id=t.tenant_id AND j.job_type='TEARDOWN' AND j.status='COMPLETED')))
                    ORDER BY t.tenant_id
                    """)
                    .param(stationTenant)
                    .param(stationTenant)
                    .query((r, n) -> new Info(r.getString(1), r.getString(2), r.getLong(3)))
                    .list();
            return rows;
        } catch (DataAccessException ex) {
            throw TNT_SOURCE_UNAVAILABLE.failure();
        }
    }

    public TenantStatus status(String tenantId, @Nullable Long reservationNo) {

        try {
            return jdbc.sql("""
                    SELECT t.*, h.applied_at, h.operation_status AS applied_status,
                    (SELECT applied_at FROM status_history WHERE tenant_id=t.tenant_id AND operation_status='ACTIVE'
                    ORDER BY applied_no LIMIT 1) AS first_active,
                    r.reservation_no,r.target_status,r.effective_at,
                    q.reservation_no AS queried_no,q.status AS queried_status,q.closed_change_no
                    FROM tenant t
                    LEFT JOIN status_history h ON h.tenant_id=t.tenant_id AND h.applied_no=t.applied_status_change_no
                    LEFT JOIN status_reservation r ON r.tenant_id=t.tenant_id AND r.status='RESERVED'
                    LEFT JOIN status_reservation q ON q.tenant_id=t.tenant_id AND q.reservation_no=?
                    WHERE t.tenant_id=?
                    """)
                    .param(reservationNo)
                    .param(tenantId)
                    .query((row, n) -> readStatus(row))
                    .optional()
                    .orElseThrow(TNT_TENANT_NOT_FOUND::failure);
        } catch (DataAccessException ex) {
            throw TNT_SOURCE_UNAVAILABLE.failure();
        }
    }

    private static @Nullable Instant instant(ResultSet row, String field) throws SQLException {
        Timestamp value = row.getTimestamp(field);
        return value == null ? null : value.toInstant();
    }

    private static TenantStatus readStatus(ResultSet r) throws SQLException {
        var applied = instant(r, "applied_at");
        var status = r.getString("operation_status");
        if (applied == null || !status.equals(r.getString("applied_status"))) throw TNT_SOURCE_UNAVAILABLE.failure();
        return new TenantStatus(
                r.getString("tenant_id"),
                new TenantStatus.Applied(
                        status, r.getLong("applied_status_change_no"), applied, instant(r, "first_active")),
                r.getLong("latest_status_change_no"),
                r.getObject("reservation_no") == null
                        ? null
                        : new TenantStatus.Reservation(
                                r.getLong("reservation_no"),
                                r.getString("target_status"),
                                r.getTimestamp("effective_at").toInstant()),
                r.getObject("queried_no") == null
                        ? null
                        : new TenantStatus.Outcome(
                                r.getLong("queried_no"),
                                r.getString("queried_status"),
                                r.getObject("closed_change_no", Long.class)),
                new TenantStatus.End(
                        r.getString("termination_type"), instant(r, "ended_at"), instant(r, "cleanup_completed_at")));
    }
}
