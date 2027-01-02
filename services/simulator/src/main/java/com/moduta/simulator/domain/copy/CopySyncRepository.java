package com.moduta.simulator.domain.copy;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 사본 대조 기록(ERD 3.12). 다음 시각을 바꾼 쪽만 대조한다. */
@Repository
@RequiredArgsConstructor
public class CopySyncRepository {

    private static final RowMapper<CopySync> ROW = (rs, row) -> new CopySync(
            rs.getString("tenant_id"),
            CopySource.valueOf(rs.getString("source")),
            rs.getObject("next_sync_at", OffsetDateTime.class),
            rs.getObject("last_synced_at", OffsetDateTime.class),
            rs.getInt("fail_count"));

    private final JdbcClient jdbc;

    /** 그 지자체의 기록이 없으면 두 원본의 기록을 만든다. 있는 기록은 바꾸지 않는다. */
    public void createIfAbsent(String tenantId, OffsetDateTime nextSyncAt) {
        jdbc.sql("""
                INSERT INTO copy_sync (tenant_id, source, next_sync_at)
                VALUES (:tenantId, 'BIKE', :next), (:tenantId, 'STATION', :next)
                ON CONFLICT (tenant_id, source) DO NOTHING
                """).param("tenantId", tenantId).param("next", nextSyncAt).update();
    }

    /** 주어진 지자체 중 대조할 때가 된 기록 */
    public List<CopySync> findDue(Collection<String> tenantIds, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT * FROM copy_sync WHERE next_sync_at <= :now AND tenant_id = ANY(:tenantIds)
                ORDER BY next_sync_at, tenant_id, source
                """)
                .param("tenantIds", tenantIds.toArray(String[]::new))
                .param("now", now)
                .query(ROW)
                .list();
    }

    public List<CopySync> findAll() {
        return jdbc.sql("SELECT * FROM copy_sync ORDER BY tenant_id, source")
                .query(ROW)
                .list();
    }

    /** 이번 대조를 맡는다. 0이면 다른 pod가 먼저 맡았다. */
    public int claimIfDue(CopySync sync, OffsetDateTime next) {
        return jdbc.sql("""
                UPDATE copy_sync SET next_sync_at = :next
                WHERE tenant_id = :tenantId AND source = :source AND next_sync_at = :read
                """)
                .param("next", next)
                .param("tenantId", sync.tenantId())
                .param("source", sync.source().name())
                .param("read", sync.nextSyncAt())
                .update();
    }

    public void markSynced(CopySync sync, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE copy_sync SET last_synced_at = :now, fail_count = 0
                WHERE tenant_id = :tenantId AND source = :source
                """)
                .param("now", now)
                .param("tenantId", sync.tenantId())
                .param("source", sync.source().name())
                .update();
    }

    public void markFailed(CopySync sync, OffsetDateTime retryAt) {
        jdbc.sql("""
                UPDATE copy_sync SET next_sync_at = :retryAt, fail_count = fail_count + 1
                WHERE tenant_id = :tenantId AND source = :source
                """)
                .param("retryAt", retryAt)
                .param("tenantId", sync.tenantId())
                .param("source", sync.source().name())
                .update();
    }
}
