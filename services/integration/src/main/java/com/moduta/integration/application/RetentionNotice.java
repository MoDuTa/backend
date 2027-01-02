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
        var versions = db.sql("""
with recursive chain as (
select migration_id,previous_id,legacy_org_id,0 depth from migration where migration_id=? and phase='FINAL' and is_current and status='VERIFIED' and revoked_at is null
union all
select b.migration_id,b.previous_id,b.legacy_org_id,c.depth+1 from chain c join migration b on b.migration_id=c.previous_id and b.legacy_org_id=c.legacy_org_id
where b.phase='FINAL' and b.status='VERIFIED' and b.revoked_at is null
) select c.migration_id from chain c join migration v using(migration_id) where v.precheck_failed_at is null and v.phone_checked_at is not null order by depth desc
""").param(id).query(String.class).list();
        boolean complete = !versions.isEmpty();
        for (var version : versions) complete = sendVersion(version, id) && complete;
        return complete;
    }

    private boolean sendVersion(String id, String current) {
        var targets = db.sql("""
select b.legacy_org_id,r.migration_id,b.source_version,anchor.migration_id,q.request_id,o.source_system_id,o.legacy_member_id,o.issue_seq,m.retention_years
from migration b join migration_member m using(migration_id) join member_origin o using(origin_id)
join migration_member active on active.origin_id=m.origin_id and active.migration_id=?
join migration latest on latest.migration_id=active.migration_id and latest.is_current and latest.revoked_at is null and latest.status='VERIFIED'
join transfer_request q on q.origin_id=o.origin_id and q.purpose='ACCOUNT' and q.first_sent_at is not null and q.status in ('STORED','HELD')
join migration_member r on r.member_id=q.member_id
join migration registration on registration.migration_id=r.migration_id and registration.legacy_org_id=b.legacy_org_id
join lateral (
 with recursive ancestors as (
 select migration_id,previous_id,phase,phone_checked_at,precheck_failed_at from migration where migration_id=b.previous_id and legacy_org_id=b.legacy_org_id
 union
 select p.migration_id,p.previous_id,p.phase,p.phone_checked_at,p.precheck_failed_at from ancestors x join migration p on p.migration_id=x.previous_id
 where x.phase='FINAL' and (x.precheck_failed_at is not null or x.phone_checked_at is null) and p.legacy_org_id=b.legacy_org_id
 )
 select migration_id from ancestors where precheck_failed_at is null and (phase='ROSTER' or phone_checked_at is not null)
) anchor on true
left join migration_member prior on prior.origin_id=m.origin_id and prior.migration_id=anchor.migration_id
left join migration prev on prev.migration_id=prior.migration_id
where b.migration_id=? and b.phase='FINAL' and b.status='VERIFIED' and b.revoked_at is null and b.phone_checked_at is not null
and active.status<>'ENDED' and active.transfer_refused_at is null and o.terminated_at is null
and registration.migration_id in (
with recursive eligible(migration_id,previous_id) as (
 select migration_id,previous_id from migration where migration_id=?
 union
 select p.migration_id,p.previous_id from migration p join eligible e on p.migration_id=e.previous_id
)
select migration_id from eligible
)
and m.retention_request_id is distinct from q.request_id
and (prev.phase is distinct from 'FINAL' or prior.retention_request_id=q.request_id or r.migration_id=b.migration_id)
and not exists(select from migration_member done where done.origin_id=m.origin_id and done.retention_request_id=q.request_id and done.retention_result in ('ALREADY_LINKED','ALREADY_CLOSED'))
order by r.migration_id,q.request_id
""")
                .params(current, id, id)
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
        boolean complete = true;
        for (var group : targets.stream()
                .collect(java.util.stream.Collectors.groupingBy(Target::registration))
                .values()) {
            for (int i = 0; i < group.size(); i += 100) {
                try {
                    complete = deliver(id, group.subList(i, Math.min(i + 100, group.size()))) && complete;
                } catch (RuntimeException ex) {
                    complete = false;
                }
            }
        }
        return complete;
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
            if (t.previous == null
                    || t.previous.equals(id)
                    || (t.years != 1 && t.years != 3)
                    || pending.put(t.request, t) != null) return false;
            var member = members.addObject()
                    .put("accountRequestId", t.request)
                    .put("sourceSystemId", t.source)
                    .put("legacyMemberId", t.legacy)
                    .put("retentionYears", t.years);
            if (t.issue != null) member.put("issueSeq", t.issue);
        }
        JsonNode rows = client.retentions(body).path("data").path("members");
        if (!rows.isArray()) return false;
        Map<String, Integer> counts = new HashMap<>();
        for (var row : rows) counts.merge(row.path("accountRequestId").asString(""), 1, Integer::sum);
        boolean ok = true;
        for (var row : rows) {
            String request = row.path("accountRequestId").asString("");
            var t = pending.get(request);
            if (t == null
                    || counts.getOrDefault(request, 0) != 1
                    || !t.source.equals(row.path("sourceSystemId").asString(""))
                    || !t.legacy.equals(row.path("legacyMemberId").asString(""))
                    || !Objects.equals(
                            t.issue,
                            row.hasNonNull("issueSeq") ? row.path("issueSeq").asString() : null)) {
                ok = false;
                continue;
            }
            String result = row.path("result").asString("");
            String reason = row.path("reason").asString("");
            if (result.equals("REJECTED")
                    && Set.of("ALREADY_LINKED", "ALREADY_CLOSED").contains(reason)) result = reason;
            else if (!Set.of("APPLIED", "UNCHANGED").contains(result)
                    || row.hasNonNull("reason")
                    || !id.equals(row.path("finalId").asString(""))
                    || !t.previous.equals(row.path("previousId").asString(""))
                    || !t.version.equals(row.path("sourceVersion").asString(""))
                    || !row.path("retentionYears").isIntegralNumber()
                    || row.path("retentionYears").asInt() != t.years) continue;
            if (db.sql("""
update migration_member m set retention_request_id=?,retention_result=?,retention_notified_at=clock_timestamp()
from transfer_request q where m.migration_id=? and q.request_id=? and q.origin_id=m.origin_id and q.purpose='ACCOUNT' and q.status in ('STORED','HELD') and m.retention_years=? and m.retention_request_id is distinct from q.request_id
""").params(request, result, id, request, t.years).update() == 1) pending.remove(request);
        }
        return ok && pending.isEmpty();
    }
}
