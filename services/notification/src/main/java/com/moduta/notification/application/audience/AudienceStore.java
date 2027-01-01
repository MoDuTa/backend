package com.moduta.notification.application.audience;

import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-NTF-05 공지 게시·열람·삭제 P1. 회신, 복구와 삭제가 모두 같은 공지를 먼저 잠근다. */
@Repository
@RequiredArgsConstructor
class AudienceStore {
    private final JdbcClient jdbc;

    record Publication(String id, OffsetDateTime postedAt, OffsetDateTime until, String title, String body) {}

    Optional<Publication> lock(String id) {
        return jdbc.sql("""
            SELECT posted_at, audience->>'sendValidUntil', title, body
            FROM notice WHERE notice_id=? AND notice_type='IMPORTANT' AND status='POSTED'
              AND audience->>'sendValidUntil' IS NOT NULL FOR UPDATE
            """)
                .param(id)
                .query((rs, n) -> new Publication(
                        id,
                        rs.getObject(1, OffsetDateTime.class),
                        OffsetDateTime.parse(rs.getString(2)),
                        rs.getString(3),
                        rs.getString(4)))
                .optional();
    }

    record Source(
            String service,
            String scope,
            @Nullable String tenant,
            @Nullable Integer total) {}

    private JdbcClient.StatementSpec sourcesFor(String id, String extra) {
        return jdbc.sql("""
            SELECT source_service,scope_key,tenant_id,batch_total FROM audience_source
            WHERE notice_id=? AND (source_service<>'RENTAL' OR tenant_id IS NOT NULL)
            """ + extra).param(id);
    }

    private static final org.springframework.jdbc.core.RowMapper<Source> SOURCE =
            (rs, n) -> new Source(rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4, Integer.class));

    List<Source> sources(String id) {
        return sourcesFor(id, "").query(SOURCE).list();
    }

    Optional<Source> source(AudienceBatch batch) {
        return sourcesFor(
                        batch.noticeId(), " AND source_service=? AND scope_key=? AND tenant_id IS NOT DISTINCT FROM ?")
                .params(batch.source(), batch.scope())
                .param(batch.tenant())
                .query(SOURCE)
                .optional();
    }

    Optional<String> hash(AudienceBatch batch) {
        return jdbc.sql("""
            SELECT payload_hash FROM audience_batch WHERE notice_id=? AND source_service=? AND scope_key=?
              AND batch_no=? AND tenant_id IS NOT DISTINCT FROM ?
            """)
                .params(batch.noticeId(), batch.source(), batch.scope(), batch.number())
                .param(batch.tenant())
                .query(String.class)
                .optional();
    }

    void record(AudienceBatch batch, String hash, OffsetDateTime now) {
        jdbc.sql("""
            UPDATE audience_source SET batch_total=?,received_at=?
            WHERE notice_id=? AND source_service=? AND scope_key=? AND tenant_id IS NOT DISTINCT FROM ?
              AND batch_total IS NULL
            """)
                .params(batch.total(), now, batch.noticeId(), batch.source(), batch.scope())
                .param(batch.tenant())
                .update();
        jdbc.sql("""
            INSERT INTO audience_batch(notice_id,source_service,scope_key,batch_no,payload_hash,tenant_id)
            VALUES (?,?,?,?,?,?)
            """)
                .params(batch.noticeId(), batch.source(), batch.scope(), batch.number(), hash)
                .param(batch.tenant())
                .update();
    }

    List<String> newMembers(AudienceBatch batch) {
        return jdbc.sql("""
            INSERT INTO audience_member(notice_id,source_service,scope_key,batch_no,tenant_id,account_id)
            SELECT ?,?,?,?,?,id FROM unnest(?::text[]) AS a(id)
            ON CONFLICT (notice_id,account_id) DO NOTHING RETURNING account_id
            """)
                .params(batch.noticeId(), batch.source(), batch.scope(), batch.number())
                .param(batch.tenant())
                .param(batch.accounts().toArray(String[]::new))
                .query(String.class)
                .list();
    }
}
