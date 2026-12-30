package com.moduta.integration.application;

import org.springframework.jdbc.core.simple.JdbcClient;

/** F-ITG-11 회원 종료와 임시 자료 파기 */
final class EndMemberRecords {
    private EndMemberRecords() {}

    static void end(JdbcClient db, String origin, String reason) {
        end(db, origin, reason, false);
    }

    static void end(JdbcClient db, String origin, String reason, boolean revoked) {
        db.sql("""
 update recovery_task set status='CLOSED',next_attempt_at=null,lease_until=null
 where (target_kind='MEMBER' and target_ref in(select member_id from migration_member where origin_id=?))
 or (target_kind='REQUEST' and target_ref in(select request_id from transfer_request where origin_id=?))
 """).params(origin, origin).update();
        db.sql(
                        "update transfer_request set status='ENDED',finalized_at=clock_timestamp() where origin_id=? and status not in ('STORED','ENDED','REJECTED') and (not ? or purpose<>'MEMBER_CLOSE')")
                .params(origin, revoked)
                .update();
        db.sql(
                        "update migration_item set status='ENDED',reason_code=? where member_id in(select member_id from migration_member where origin_id=?) and status not in ('CONFIRMED','ENDED','EXCLUDED')")
                .params(reason, origin)
                .update();
        db.sql(
                        "delete from temporary_record where member_id in(select member_id from migration_member where origin_id=?)")
                .param(origin)
                .update();
        db.sql(
                        "update migration_member set status='ENDED',ended_at=statement_timestamp(),transfer_refused_at=case when ? then coalesce(transfer_refused_at,statement_timestamp()) else transfer_refused_at end,end_reason=?,hold_reason=null where origin_id=? and status not in ('ENDED','COMPLETED')")
                .params(revoked, reason, origin)
                .update();
        db.sql(
                        "update member_origin set terminated_at=clock_timestamp(),user_id=null,is_first_login_pending=null,first_login_source=null,first_login_completed_at=null,first_login_confirmed_at=null,account_hold_changed_at=null where origin_id=? and terminated_at is null")
                .param(origin)
                .update();
    }
}
