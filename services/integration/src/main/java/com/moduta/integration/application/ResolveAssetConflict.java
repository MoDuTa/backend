package com.moduta.integration.application;

import static com.moduta.integration.domain.ProgressError.*;

import com.moduta.common.core.number.BusinessNumbers;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ResolveAssetConflict {
    private final JdbcClient db;
    private final AssetPermission permission;
    private final BusinessNumbers ids;

    @Transactional
    public void execute(String actor, String tenant, String id, String ref) {
        if (!permission.region().equals(tenant)) throw ITG_FORBIDDEN.failure();
        if (ref == null || !ref.matches("[a-zA-Z0-9_-]{1,40}")) throw ITG_INVALID_INPUT.failure();
        if (db.sql("""
select s.submission_id from asset_submission s join exception_case e on e.target_ref=s.submission_id
where e.exception_id=? and e.target_kind='SUBMISSION' and e.error_class='ITG_ASSET_RESULT_CONFLICT'
and e.stage_code='F-ITG-14'
for update of s
""").param(id).query(String.class).optional().isEmpty()) throw ITG_NOT_FOUND.failure();
        if (!db.sql("select exists(select from tenant_state where singleton_id=1 and status='ENDED')")
                .query(Boolean.class)
                .single()) throw ITG_ACTION_BLOCKED.failure();
        if (db.sql(
                        "select exists(select from recovery_history where exception_id=? and actor_id=? and evidence_type='SERVICE_RECORD' and reason_code='CONFLICT_RESOLVED' and evidence_ref=? and result_code='RECEIVED' and exists(select from exception_case where exception_id=? and action_status='RESOLVED'))")
                .params(id, actor, ref, id)
                .query(Boolean.class)
                .single()) return;
        if (db.sql("""
update exception_case e set action_status='RESOLVED',required_evidence=null,resolved_at=clock_timestamp()
where exception_id=? and action_status='NEEDED' and required_evidence='SERVICE_RECORD' and resolved_at is null
and exists(select from asset_submission where submission_id=e.target_ref and status='HELD')
and not exists(select from exception_case c where c.target_kind='SUBMISSION' and c.target_ref=e.target_ref
and c.error_class=e.error_class and c.action_status='CLOSED')
""").param(id).update() != 1) throw ITG_ACTION_BLOCKED.failure();
        db.sql("""
insert into recovery_history(history_id,exception_id,action_ref,actor_id,occurred_at,result_code,reason_code,evidence_type,evidence_ref)
values(?,?,?,?,clock_timestamp(),'RECEIVED','CONFLICT_RESOLVED','SERVICE_RECORD',?),
(?,?,?,null,clock_timestamp(),'RESOLVED',null,'SERVICE_RECORD',?)
""")
                .params(number(), id, number(), actor, ref, number(), id, number(), ref)
                .update();
    }

    private String number() {
        return ids.nextUuid().toString();
    }
}
