package com.moduta.account.application.manualcheck;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;

/** F-ACC-31 수동 확인 건 조회·배정. 목록에는 원 요청 대상과 메모를 읽지 않는다. */
public record ManualCheckSummary(
        String manualCheckId,
        String kind,
        String status,
        @Nullable String closeReason,
        String originRequestId,
        @Nullable String tenantId,
        @Nullable String assigneeAccountId,
        @Nullable String assigneeLoginId,
        long assignSeq,
        @Nullable String lastResult,
        @Nullable OffsetDateTime lastCheckedAt,
        int recheckCount,
        OffsetDateTime openedAt,
        @Nullable OffsetDateTime closedAt) {
    static final String SELECT = """
        SELECT m.manual_check_id,m.kind,m.status,m.close_reason,coalesce(m.withdrawal_id,m.stop_id) AS origin_id,
               m.tenant_id,m.assignee_id,a.login_id,m.assign_seq,m.last_result,m.last_checked_at,
               m.recheck_count,m.opened_at,m.closed_at
        """;

    static final String FROM = """
        FROM manual_check m LEFT JOIN account a ON a.account_id=m.assignee_id AND a.tenant_id IS NULL
        """;

    static OffsetDateTime time(Timestamp value) {
        return value.toInstant().atOffset(ZoneOffset.ofHours(9));
    }

    static @Nullable OffsetDateTime optionalTime(@Nullable Timestamp value) {
        return value == null ? null : time(value);
    }

    static ManualCheckSummary read(ResultSet row) throws SQLException {
        return new ManualCheckSummary(
                row.getString("manual_check_id"),
                row.getString("kind"),
                row.getString("status"),
                row.getString("close_reason"),
                row.getString("origin_id"),
                row.getString("tenant_id"),
                row.getString("assignee_id"),
                row.getString("login_id"),
                row.getLong("assign_seq"),
                row.getString("last_result"),
                optionalTime(row.getTimestamp("last_checked_at")),
                row.getInt("recheck_count"),
                time(row.getTimestamp("opened_at")),
                optionalTime(row.getTimestamp("closed_at")));
    }
}
