package com.moduta.report.domain.report;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-RPT-07·09 ReportNoticeRepositoryCustom 구현체. */
@RequiredArgsConstructor
public class ReportNoticeRepositoryCustomImpl implements ReportNoticeRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public int insertIfAbsent(
            String reportId,
            NoticeType noticeType,
            Instant requestedAt,
            UUID eventId,
            @Nullable RealertScope realertScope,
            @Nullable CloseReason closeReason,
            @Nullable NoticeChannel channel) {
        return jdbc.sql("""
                INSERT INTO report_notice (report_id, notice_type, requested_at, event_id, realert_scope, close_reason, channel)
                VALUES (:reportId, :noticeType, :requestedAt, :eventId, :realertScope, :closeReason, :channel)
                ON CONFLICT (report_id, notice_type) DO NOTHING
                """)
                .param("reportId", reportId)
                .param("noticeType", noticeType.name())
                .param("requestedAt", Timestamp.from(requestedAt))
                .param("eventId", eventId)
                .param("realertScope", realertScope == null ? null : realertScope.name(), Types.VARCHAR)
                .param("closeReason", closeReason == null ? null : closeReason.name(), Types.VARCHAR)
                .param("channel", channel == null ? null : channel.name(), Types.VARCHAR)
                .update();
    }
}
