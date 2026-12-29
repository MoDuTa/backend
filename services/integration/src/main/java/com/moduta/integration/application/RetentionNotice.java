package com.moduta.integration.application;

import com.moduta.integration.infra.MigrationAccountClient;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** D-ITG-51 / API-ACC-96 */
@Service
@RequiredArgsConstructor
public class RetentionNotice {
    private final JdbcClient db;
    private final MigrationAccountClient client;
    private final tools.jackson.databind.json.JsonMapper json;

    private record Target(
            String org,
            String registration,
            String version,
            String previous,
            String request,
            String source,
            String legacy,
            @Nullable String issue,
            int years) {}

    public boolean send(String id) {
        var targets = db.sql("""
select b.legacy_org_id,r.migration_id,b.source_version,b.previous_id,q.request_id,o.source_system_id,o.legacy_member_id,o.issue_seq,m.retention_years
from migration b join migration_member m using(migration_id) join member_origin o using(origin_id)
left join transfer_request q on q.origin_id=o.origin_id and q.purpose='ACCOUNT' and q.first_sent_at is not null and q.status not in ('ENDED','REJECTED')
left join migration_member r on r.member_id=q.member_id
where b.migration_id=? and b.is_current and b.phase='FINAL' and b.status='VERIFIED' and b.revoked_at is null and b.phone_checked_at is not null
and m.status<>'ENDED' and m.transfer_refused_at is null and o.terminated_at is null order by r.migration_id,q.request_id
""")
                .param(id)
                .query((r, i) -> new Target(
                        r.getString(1),
                        r.getString(2),
                        r.getString(3),
                        r.getString(4),
                        r.getString(5),
                        r.getString(6),
                        r.getString(7),
                        r.getString(8),
                        r.getInt(9)))
                .list();
        if (targets.isEmpty()
                || targets.stream()
                        .anyMatch(t -> t.registration == null
                                || t.previous == null
                                || t.previous.equals(id)
                                || t.request == null
                                || (t.years != 1 && t.years != 3))) return false;
        for (var group : targets.stream()
                .collect(java.util.stream.Collectors.groupingBy(Target::registration))
                .values()) {
            for (int i = 0; i < group.size(); i += 100)
                if (!deliver(id, group.subList(i, Math.min(i + 100, group.size())))) return false;
        }
        return db.sql(
                        "select exists(select from migration where migration_id=? and is_current and revoked_at is null and status='VERIFIED')")
                .param(id)
                .query(Boolean.class)
                .single();
    }

    private boolean deliver(String id, List<Target> group) {
        var first = group.getFirst();
        var body = json.createObjectNode()
                .put("legacyOrgId", first.org)
                .put("migrationRef", first.registration)
                .put("sourceVersion", first.version)
                .put("finalId", id)
                .put("previousId", first.previous);
        var members = body.putArray("members");
        Map<String, Target> pending = new HashMap<>();
        for (var t : group) {
            if (pending.put(t.request, t) != null) return false;
            var member = members.addObject()
                    .put("accountRequestId", t.request)
                    .put("sourceSystemId", t.source)
                    .put("legacyMemberId", t.legacy)
                    .put("retentionYears", t.years);
            if (t.issue != null) member.put("issueSeq", t.issue);
        }
        JsonNode rows = client.retentions(body).path("data").path("members");
        if (!rows.isArray()) return false;
        for (var row : rows) {
            var t = pending.remove(row.path("accountRequestId").asString(""));
            if (t == null
                    || !Set.of("APPLIED", "UNCHANGED")
                            .contains(row.path("result").asString(""))
                    || row.hasNonNull("reason")
                    || !t.source.equals(row.path("sourceSystemId").asString(""))
                    || !t.legacy.equals(row.path("legacyMemberId").asString(""))
                    || !Objects.equals(
                            t.issue,
                            row.hasNonNull("issueSeq") ? row.path("issueSeq").asString() : null)
                    || !id.equals(row.path("finalId").asString(""))
                    || !t.previous.equals(row.path("previousId").asString(""))
                    || !t.version.equals(row.path("sourceVersion").asString(""))
                    || !row.path("retentionYears").isIntegralNumber()
                    || row.path("retentionYears").asInt() != t.years) return false;
        }
        return pending.isEmpty();
    }
}
