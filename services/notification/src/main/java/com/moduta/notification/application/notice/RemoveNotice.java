package com.moduta.notification.application.notice;

import static com.moduta.notification.domain.NotificationError.*;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.notification.application.notice.dto.NoticeWriteResult;
import java.time.*;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-NTF-05 공지 게시·열람·삭제 A2 */
@Component
@RequiredArgsConstructor
public class RemoveNotice {
    private final JdbcClient jdbc;
    private final DatabaseTime time;

    private record Publication(
            String type, OffsetDateTime postedAt, @Nullable OffsetDateTime removedAt) {}

    @Transactional
    public NoticeWriteResult.Removed execute(String id, String operator) {
        // 개인 알림을 추가하는 트랜잭션의 FOR SHARE와 직렬화한다.
        Publication notice = jdbc.sql("""
            SELECT notice_type,posted_at,removed_at FROM notice WHERE notice_id=? FOR UPDATE
            """)
                .param(id)
                .query((rs, n) -> new Publication(
                        rs.getString(1), rs.getObject(2, OffsetDateTime.class), rs.getObject(3, OffsetDateTime.class)))
                .optional()
                .orElseThrow(NTF_NOTICE_NOT_FOUND::failure);
        boolean important = "IMPORTANT".equals(notice.type());
        if (!important && !"GENERAL".equals(notice.type())) throw NTF_NOTICE_NOT_DELETABLE.failure();
        OffsetDateTime removed = notice.removedAt();
        if (removed == null) {
            removed = time.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
            if (removed.isBefore(notice.postedAt())) removed = notice.postedAt();
            jdbc.sql("""
                UPDATE notice SET status='REMOVED',removed_at=?,removed_by=?
                WHERE notice_id=? AND status='POSTED'
                """).params(removed, operator, id).update();
            if (important) stopDelivery(id, removed);
        }
        return NoticeWriteResult.Removed.builder()
                .noticeId(id)
                .status("REMOVED")
                .removedAt(removed.withOffsetSameInstant(ZoneOffset.ofHours(9)))
                .build();
    }

    private void stopDelivery(String id, OffsetDateTime removed) {
        jdbc.sql("""
            WITH stopped AS (
                UPDATE delivery d SET status='SKIPPED',next_attempt_at=NULL
                FROM send_request r
                WHERE r.notice_id=? AND r.request_id=d.request_id
                    AND r.tenant_id IS NOT DISTINCT FROM d.tenant_id
                    AND d.status IN ('PENDING','TEMP_FAILED')
                RETURNING d.delivery_id,d.tenant_id
            )
            INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
            SELECT s.delivery_id,coalesce((SELECT max(attempt_no) FROM delivery_attempt a
                    WHERE a.delivery_id=s.delivery_id),0)+1,s.tenant_id,?,?,'SKIPPED','NOTICE_REMOVED'
            FROM stopped s
            """).params(id, removed, removed).update();
    }
}
