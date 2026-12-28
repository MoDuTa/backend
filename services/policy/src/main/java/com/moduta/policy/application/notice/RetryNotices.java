package com.moduta.policy.application.notice;

import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-POL-05·07·08·16 공지 완료 확인. 미회신 작업의 재시도 시각과 새 이벤트를 함께 저장한다. */
@Service
@RequiredArgsConstructor
public class RetryNotices {
    private static final int BATCH_SIZE = 100;
    private final TransactionTemplate transaction;
    private final JdbcClient jdbc;
    private final DatabaseTime databaseTime;
    private final NoticeRequests requests;

    private record Pending(String changeId, @Nullable String tenantId) {}

    public int execute() {
        // 이번 회차의 기준 시각을 고정하고 묶음마다 커밋해 회신이 오래 기다리지 않게 한다.
        Instant cutoff = databaseTime.now();
        int total = 0;
        int size;
        do {
            size = Objects.requireNonNull(transaction.execute(status -> retryBatch(cutoff)));
            total += size;
        } while (size == BATCH_SIZE);
        return total;
    }

    private int retryBatch(Instant cutoff) {
        var pending = jdbc.sql("""
                WITH due AS (
                    SELECT change_id, tenant_id FROM notice_dispatch
                    WHERE completed_at IS NULL AND next_attempt_at <= :now
                    ORDER BY next_attempt_at, change_no, change_id LIMIT :limit
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE notice_dispatch n SET next_attempt_at = :next
                FROM due
                WHERE n.change_id = due.change_id AND n.tenant_id IS NOT DISTINCT FROM due.tenant_id
                  AND n.completed_at IS NULL
                RETURNING n.change_id, n.tenant_id
                """)
                .param("limit", BATCH_SIZE)
                .param("now", Timestamp.from(cutoff))
                .param("next", Timestamp.from(databaseTime.now().plus(NoticeRequests.RETRY_INTERVAL)))
                .query((rs, i) -> new Pending(rs.getString("change_id"), rs.getString("tenant_id")))
                .list();
        for (var request : pending) {
            requests.enqueue(request.changeId(), request.tenantId());
        }
        return pending.size();
    }
}
