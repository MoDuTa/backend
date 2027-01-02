package com.moduta.integration.application;

import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.integration.domain.ConflictReadError;
import com.moduta.integration.domain.ProgressError;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ReadAssetConflicts {
    private final JdbcClient db;
    private final AssetPermission permission;
    private final CursorCodec cursors;
    private final com.moduta.common.persistence.DatabaseTime databaseTime;

    public record Position(@Nullable String exceptionId, long expiresAtMillis) {}

    public record Item(
            String tenantId,
            String submissionId,
            String exceptionId,
            @Nullable String fileKind,
            @Nullable Integer rowNo,
            String actionStatus,
            boolean blockedByClosed) {}

    public PageResponse<Item> execute(String user, String tenant, @Nullable String cursor, int size) {
        if (!permission.region().equals(tenant)) throw ConflictReadError.ITG_FORBIDDEN.failure();
        long now = databaseTime.now().toEpochMilli();
        long limit = now + java.time.Duration.ofMinutes(15).toMillis();
        var position = cursors.decode(cursor, Position.class, "API-ITG-14", user, tenant, size);
        String after = position == null ? null : position.exceptionId();
        long expiresAt = position == null ? limit : position.expiresAtMillis();
        if (position != null
                && (expiresAt <= now || expiresAt > limit || after == null || !after.matches("[A-Za-z0-9_-]{1,40}")))
            throw ProgressError.ITG_INVALID_CURSOR.failure();
        String state = db.sql("select status from tenant_state where singleton_id=1")
                .query(String.class)
                .optional()
                .orElseThrow(ConflictReadError.ITG_UNAVAILABLE::failure);
        if (!state.equals("ENDED")) throw ConflictReadError.ITG_STATE_BLOCKED.failure();
        var rows = db.sql("""
select e.target_ref,e.exception_id,e.file_kind,e.line_no,e.action_status,
exists(select from exception_case c where c.target_kind='SUBMISSION'
and c.target_ref=e.target_ref and c.error_class=e.error_class and c.action_status='CLOSED')
from exception_case e join asset_submission s on s.submission_id=e.target_ref
where e.target_kind='SUBMISSION' and e.stage_code='F-ITG-14'
and e.error_class='ITG_ASSET_RESULT_CONFLICT' and e.resolved_at is null
and s.status='HELD' and e.exception_id>?
order by e.exception_id limit ?
""")
                .params(after == null ? "" : after, size + 1)
                .query((rs, i) -> new Item(
                        tenant,
                        rs.getString(1),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getObject(4, Integer.class),
                        rs.getString(5),
                        rs.getBoolean(6)))
                .list();
        var page = rows.subList(0, Math.min(size, rows.size()));
        return PageResponse.of(
                page,
                rows.size() > size
                        ? cursors.encode(
                                new Position(page.getLast().exceptionId(), expiresAt), "API-ITG-14", user, tenant, size)
                        : null,
                size);
    }
}
