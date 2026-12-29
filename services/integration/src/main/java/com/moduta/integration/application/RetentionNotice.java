package com.moduta.integration.application;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** D-ITG-51 검증된 확정본의 보관 연수 전달. Account 상세 계약 확정 전 포트만 제공한다. */
@Service
@RequiredArgsConstructor
public class RetentionNotice {
    private final JdbcClient db;

    public record Period(String accountRequestId, int years) {}

    public record Version(
            String org,
            String migrationRef,
            @Nullable String previousRef,
            String sourceVersion,
            List<Period> members) {}

    public interface Receiver {
        boolean accept(Version version);
    }

    public boolean send(String migration, Receiver receiver) {
        var rows = db.sql("""
select b.legacy_org_id,b.previous_id,b.source_version,q.request_id,m.retention_years
from migration b join migration_member m using(migration_id)
left join lateral (select request_id from transfer_request where origin_id=m.origin_id and purpose='ACCOUNT'
 and first_sent_at is not null and status not in ('ENDED','REJECTED') order by first_sent_at desc,request_id desc limit 1) q on true
where b.migration_id=? and b.is_current and b.phase='FINAL' and b.status='VERIFIED' and b.revoked_at is null
and m.status<>'ENDED' order by m.origin_id
""")
                .param(migration)
                .query((r, i) -> new Version(
                        r.getString(1),
                        migration,
                        r.getString(2),
                        r.getString(3),
                        List.of(new Period(r.getString(4) == null ? "" : r.getString(4), r.getInt(5)))))
                .list();
        if (rows.isEmpty()) return false;
        var members = rows.stream().map(r -> r.members.getFirst()).toList();
        if (members.stream().anyMatch(m -> m.accountRequestId.isBlank() || (m.years != 1 && m.years != 3)))
            return false;
        var first = rows.getFirst();
        return receiver.accept(new Version(first.org, migration, first.previousRef, first.sourceVersion, members));
    }
}
