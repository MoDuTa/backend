package com.moduta.billing.domain.copy;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 지자체마다 마지막으로 반영한 정책 변경 순서와 다음에 대조할 때(ERD 3.24). */
@Repository
@RequiredArgsConstructor
public class PolicySyncRepository {

    private final JdbcClient jdbc;

    /**
     * 한 지자체의 정책 사본을 바꾸는 쪽끼리 차례를 세우고, 마지막으로 반영한 변경 순서를 읽는다. 받은 적이 없으면 0이다.
     *
     * <p>처음 만드는 행은 아직 맞춘 적이 없으므로 바로 대조할 때가 된 것으로 둔다.
     */
    public long lock(String tenantId) {
        jdbc.sql("""
                INSERT INTO policy_sync (tenant_id, last_change_seq, synced_at) VALUES (?, 0, to_timestamp(0))
                ON CONFLICT (tenant_id) DO NOTHING
                """).param(tenantId).update();
        return jdbc.sql("SELECT last_change_seq FROM policy_sync WHERE tenant_id = ? FOR UPDATE")
                .param(tenantId)
                .query(Long.class)
                .single();
    }

    /** 이어진 변경 하나를 반영했다고 남긴다. 다음에 대조할 때({@code synced_at}, {@code retry_at})는 그대로 둔다. */
    public void saveApplied(String tenantId, long changeSeq) {
        jdbc.sql("UPDATE policy_sync SET last_change_seq = :changeSeq WHERE tenant_id = :tenantId")
                .param("changeSeq", changeSeq)
                .param("tenantId", tenantId)
                .update();
    }

    /**
     * 원본의 전체로 바꿨다고 남긴다. 한 지자체만 맞춘 것이므로 모든 지자체를 대조한 시각({@code synced_at})은 그대로 둔다.
     *
     * <p>묻기 시작한 뒤에 다른 복구가 적은 다시 물을 때는 지우지 않는다.
     */
    public void saveRestored(String tenantId, long changeSeq, OffsetDateTime startedAt) {
        jdbc.sql("""
                UPDATE policy_sync
                SET last_change_seq = :changeSeq, retry_at = CASE WHEN retry_at > :startedAt THEN retry_at END
                WHERE tenant_id = :tenantId
                """)
                .param("changeSeq", changeSeq)
                .param("startedAt", startedAt)
                .param("tenantId", tenantId)
                .update();
    }

    /** 원본이 답하지 않아 아직 다시 묻지 않을 지자체인지 */
    public boolean isWaitingRetry(String tenantId, OffsetDateTime now) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM policy_sync WHERE tenant_id = :tenantId AND retry_at > :now)")
                .param("tenantId", tenantId)
                .param("now", now)
                .query(Boolean.class)
                .single();
    }

    /** 원본이 답하지 않아 다시 물을 때를 적는다. 묻기 시작한 뒤에 다른 복구가 이미 적었으면 미루지 않는다. */
    public void saveRetryAt(String tenantId, OffsetDateTime retryAt, OffsetDateTime startedAt) {
        jdbc.sql("""
                UPDATE policy_sync SET retry_at = :retryAt
                WHERE tenant_id = :tenantId AND (retry_at IS NULL OR retry_at <= :startedAt)
                """)
                .param("retryAt", retryAt)
                .param("tenantId", tenantId)
                .param("startedAt", startedAt)
                .update();
    }

    /** 사본이 하나도 없거나, 다시 물을 때가 됐거나, 대조한 지 하루가 지난 지자체가 있는지 */
    public boolean isReconcileDue(OffsetDateTime now) {
        return jdbc.sql("""
                SELECT NOT EXISTS (SELECT 1 FROM policy_sync)
                    OR EXISTS (SELECT 1 FROM policy_sync
                               WHERE COALESCE(retry_at, synced_at + interval '1 day') <= :now)
                """).param("now", now).query(Boolean.class).single();
    }

    /** 대조할 때가 된 지자체를 미룬다. */
    public void postponeDue(OffsetDateTime now, OffsetDateTime retryAt) {
        jdbc.sql("""
                UPDATE policy_sync SET retry_at = :retryAt
                WHERE COALESCE(retry_at, synced_at + interval '1 day') <= :now
                """).param("retryAt", retryAt).param("now", now).update();
    }

    /** 대조를 마쳤다고 남긴다. 시작한 뒤에 다시 묻기로 한 지자체는 원본이 답하지 않은 것이므로 그대로 둔다. */
    public void saveReconciled(OffsetDateTime startedAt, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE policy_sync SET synced_at = :now, retry_at = NULL
                WHERE retry_at IS NULL OR retry_at <= :startedAt
                """).param("now", now).param("startedAt", startedAt).update();
    }

    /** 현재 버전이 있는 지자체마다 마지막으로 반영한 변경 순서. 현재 버전이 없으면 원본에서 다시 받아야 하므로 뺀다. */
    public Map<String, Long> findLastChangeSeqsWithCurrentVersion(OffsetDateTime now) {
        return jdbc
                .sql("""
                SELECT tenant_id, last_change_seq FROM policy_sync s
                WHERE EXISTS (SELECT 1 FROM policy_copy c WHERE c.tenant_id = s.tenant_id AND c.effective_at <= :now)
                """)
                .param("now", now)
                .query((rs, row) -> Map.entry(rs.getString("tenant_id"), rs.getLong("last_change_seq")))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
