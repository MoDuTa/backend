package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-TNT-18 실제 상태 변경 이력 제공. 현재 번호와 이력은 한 스냅샷에서 읽는다. */
@Service
@RequiredArgsConstructor
public class ListStatusHistory {
    private final JdbcClient jdbc;

    public record Entry(
            @Nullable Long previousAppliedNo, long appliedNo, String operationStatus, OffsetDateTime appliedAt) {}

    public record Result(
            String tenantId,
            long appliedNo,
            boolean isComplete,
            @Nullable Long incompleteAfterAppliedNo,
            List<Entry> histories) {}

    public Result execute(String id, @Nullable Long after, @Nullable OffsetDateTime from, @Nullable OffsetDateTime to) {
        TenantRegistration.id(id);
        if ((after != null && (after < 0 || from != null))
                || (from == null) != (to == null)
                || (from != null && to != null && !from.isBefore(to))) throw TNT_INVALID_INPUT.failure();
        try {
            return jdbc.sql("""
                SELECT t.applied_status_change_no,h.previous_applied_no,h.applied_no,h.operation_status,h.applied_at
                FROM tenant t LEFT JOIN status_history h ON h.tenant_id=t.tenant_id AND h.applied_no>?
                WHERE t.tenant_id=? ORDER BY h.applied_no
                """).params(after == null ? 0L : after, id).query(rs -> {
                if (!rs.next()) throw TNT_TENANT_NOT_FOUND.failure();
                long current = rs.getLong(1);
                long previous = after == null ? 0 : after;
                Long gap = null;
                List<Entry> entries = new ArrayList<>();
                // 기간 바로 앞의 전이와 끝 이후 첫 전이도 비교해야 양쪽 경계의 누락을 찾을 수 있다.
                do {
                    if (rs.getObject(3) == null) break;
                    var entry = new Entry(
                            rs.getObject(2, Long.class),
                            rs.getLong(3),
                            rs.getString(4),
                            rs.getTimestamp(5).toInstant().atOffset(StatusReservations.KST));
                    boolean before = from != null && entry.appliedAt.isBefore(from);
                    boolean linked = previous == 0
                            ? entry.appliedNo == 1 && entry.previousAppliedNo == null
                            : Objects.equals(entry.previousAppliedNo, previous);
                    if (!before && !linked && gap == null) gap = previous;
                    if (to != null && !entry.appliedAt.isBefore(to))
                        return new Result(id, current, gap == null, gap, entries);
                    if (!before) entries.add(entry);
                    previous = entry.appliedNo;
                } while (rs.next());
                if (gap == null && previous != current) gap = Math.min(previous, current);
                return new Result(id, current, gap == null, gap, entries);
            });
        } catch (DataAccessException failure) {
            throw TNT_SOURCE_UNAVAILABLE.failure();
        }
    }
}
