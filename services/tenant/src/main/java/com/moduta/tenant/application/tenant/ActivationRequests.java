package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.page.CursorCodec;
import java.sql.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-TNT-09 활성화·재개 요청 목록·상세. 커서는 정렬 위치만 지정하고 관할은 항상 조회 조건에 둔다. */
@Service
@RequiredArgsConstructor
public class ActivationRequests {
    private final JdbcClient jdbc;
    private final CursorCodec cursors;
    private final Readiness readiness;

    public record Summary(
            String requestId,
            String tenantId,
            String tenantName,
            String requestType,
            String status,
            String reason,
            OffsetDateTime submittedAt,
            @Nullable OffsetDateTime handledAt) {}

    public record Submission(
            boolean isPolicyReady,
            int passCount,
            int returnStationCount,
            int rentableStationCount,
            int driverCount,
            @Nullable String migrationReason,
            @JsonUnwrapped Readiness.Evidence evidence) {}

    public record Document(String documentNo, LocalDate receivedOn) {}

    public record Detail(
            @JsonUnwrapped Summary request,
            String submittedBy,
            @Nullable String handledBy,
            @Nullable String rejectReason,
            @Nullable Document acceptanceDocument,
            Submission submittedCheck,
            Readiness.@Nullable Evidence acceptedCheck,
            Readiness.@Nullable Check currentCheck) {}

    record Row(
            Summary request,
            String submittedBy,
            @Nullable String handledBy,
            @Nullable String rejectReason,
            @Nullable Document document,
            Submission submission,
            Readiness.@Nullable Evidence accepted,
            String status,
            long version,
            long applied) {
        void pending() {
            if (!"PENDING".equals(request.status)) throw TNT_REQUEST_ALREADY_HANDLED.failure();
        }

        boolean eligible() {
            return request.requestType.equals("ACTIVATE") ? status.equals("READY") : status.equals("PAUSED");
        }
    }

    private record Position(int rank, Instant at, String positionId) {}

    static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
    private static final String SELECT = """
            SELECT a.*,t.tenant_name,t.operation_status,t.version,t.applied_status_change_no
            FROM activation_request a JOIN tenant t USING(tenant_id)
            """;

    PageResponse<Summary> list(
            String area,
            @Nullable String id,
            @Nullable String state,
            @Nullable String type,
            @Nullable String cursor,
            int size) {
        if (id != null) TenantRegistration.id(id);
        if (size < 1
                || size > 100
                || (state != null
                        && !Set.of("PENDING", "ACCEPTED", "CANCELLED", "REJECTED", "INVALID")
                                .contains(state))
                || (type != null && !Set.of("ACTIVATE", "RESUME").contains(type))) throw TNT_INVALID_INPUT.failure();
        var after = cursors.decode(cursor, Position.class, area, id, state, type);
        if (after != null
                && (after.at == null
                        || after.positionId == null
                        || !after.positionId.matches(UUID_V7)
                        || after.rank < 0
                        || after.rank > 1)) throw TNT_INVALID_INPUT.failure();
        var rows = jdbc.sql(SELECT + """
            WHERE (cast(:id as varchar) IS NULL OR a.tenant_id=:id)
              AND (cast(:state as varchar) IS NULL OR a.status=:state)
              AND (cast(:type as varchar) IS NULL OR a.request_type=:type)
              AND (CASE WHEN a.status='PENDING' THEN 0 ELSE 1 END,a.submitted_at,a.request_id) > (:rank,:at,:last)
            ORDER BY CASE WHEN a.status='PENDING' THEN 0 ELSE 1 END,a.submitted_at,a.request_id LIMIT :limit
            """)
                .param("id", id)
                .param("state", state)
                .param("type", type)
                .param("rank", after == null ? -1 : after.rank)
                .param("at", Timestamp.from(after == null ? Instant.EPOCH : after.at))
                .param("last", after == null ? "" : after.positionId)
                .param("limit", size + 1)
                .query((r, n) -> summary(r))
                .list();
        var page = rows.subList(0, Math.min(size, rows.size()));
        Position next = null;
        if (rows.size() > size) {
            var last = page.getLast();
            next = new Position(last.status.equals("PENDING") ? 0 : 1, last.submittedAt.toInstant(), last.requestId);
        }
        return PageResponse.of(page, cursors.encode(next, area, id, state, type), page.size());
    }

    public sealed interface Query permits ListQuery, DetailQuery {}

    public record ListQuery(
            String area,
            @Nullable String tenant,
            @Nullable String status,
            @Nullable String type,
            @Nullable String cursor,
            int size)
            implements Query {}

    public record DetailQuery(@Nullable String tenant, String request) implements Query {}

    public Object execute(Query query) {
        return switch (query) {
            case ListQuery q -> list(q.area, q.tenant, q.status, q.type, q.cursor, q.size);
            case DetailQuery q -> {
                var row = load(q.tenant, q.request, false);
                var current = row.request.status.equals("PENDING") && row.eligible()
                        ? readiness
                                .evaluate(row.request.tenantId, row.request.requestType, row.submission.evidence)
                                .check()
                        : null;
                yield new Detail(
                        row.request,
                        row.submittedBy,
                        row.handledBy,
                        row.rejectReason,
                        row.document,
                        row.submission,
                        row.accepted,
                        current);
            }
        };
    }

    Row load(@Nullable String scope, String request, boolean lock) {
        if (!request.matches(UUID_V7)) throw TNT_INVALID_INPUT.failure();
        var row = jdbc.sql("""
            SELECT a.*,t.tenant_name,t.operation_status,t.version,t.applied_status_change_no,h.document_no,h.received_on
            FROM activation_request a JOIN tenant t USING(tenant_id)
            LEFT JOIN operation_history h ON h.tenant_id=a.tenant_id AND h.request_id=a.request_id AND h.operation_type='ACCEPT'
            WHERE a.request_id=:request AND (cast(:scope as varchar) IS NULL OR a.tenant_id=:scope)
            """ + (lock ? " FOR UPDATE OF a" : ""))
                .param("request", request)
                .param("scope", scope)
                .query((r, n) -> {
                    var summary = summary(r);
                    var submission = new Submission(
                            r.getBoolean("is_policy_ready"),
                            r.getInt("pass_count"),
                            r.getInt("return_station_count"),
                            r.getInt("rentable_station_count"),
                            r.getInt("driver_count"),
                            r.getString("migration_reason"),
                            new Readiness.Evidence(
                                    r.getString("migration_check"),
                                    r.getObject("policy_source_revision", Long.class),
                                    r.getString("import_version_id")));
                    var document = r.getString("document_no") == null
                            ? null
                            : new Document(r.getString("document_no"), r.getObject("received_on", LocalDate.class));
                    var accepted = summary.status.equals("ACCEPTED")
                            ? new Readiness.Evidence(
                                    r.getString("accepted_migration_check"),
                                    r.getObject("accepted_source_revision", Long.class),
                                    r.getString("accepted_import_version_id"))
                            : null;
                    return new Row(
                            summary,
                            r.getString("submitted_by"),
                            r.getString("handled_by"),
                            r.getString("reject_reason"),
                            document,
                            submission,
                            accepted,
                            r.getString("operation_status"),
                            r.getLong("version"),
                            r.getLong("applied_status_change_no"));
                })
                .optional();
        if (row.isPresent()) return row.get();
        if (scope != null
                && jdbc.sql("SELECT EXISTS(SELECT FROM activation_request WHERE request_id=? AND tenant_id<>?)")
                        .params(request, scope)
                        .query(Boolean.class)
                        .single()) throw TNT_TENANT_SCOPE_DENIED.failure();
        throw TNT_REQUEST_NOT_FOUND.failure();
    }

    private static Summary summary(ResultSet r) throws SQLException {
        var handled = r.getTimestamp("handled_at");
        return new Summary(
                r.getString("request_id"),
                r.getString("tenant_id"),
                r.getString("tenant_name"),
                r.getString("request_type"),
                r.getString("status"),
                r.getString("reason"),
                r.getTimestamp("submitted_at").toInstant().atOffset(ZoneOffset.ofHours(9)),
                handled == null ? null : handled.toInstant().atOffset(ZoneOffset.ofHours(9)));
    }
}
