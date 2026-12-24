package com.moduta.integration;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-ITG-09·15 V1과 최신 스키마에서 공통으로 쓸 수 있는 가상 이관 자료. */
final class MigrationFixtures {
    private final JdbcClient db;

    MigrationFixtures(JdbcClient db) {
        this.db = db;
    }

    void tenant(String since) {
        db.sql("""
                INSERT INTO tenant_state(status,decision_flags,applied_no,applied_at,change_no,
                    migration_scope,scope_ref,scope_org_ids,scope_confirmed_at,service_opened_at)
                VALUES ('ACTIVE','{}',1,now(),1,'REQUIRED','scope','["ORG"]',now(),now()-cast(? as interval))
                """).param(since).update();
    }

    void batch(String id, @Nullable String previous, String phase) {
        db.sql("""
                INSERT INTO migration(migration_id,previous_id,bundle_ref,legacy_org_id,phase,transfer_scope_ref,
                    cutoff_at,source_version,manifest_hash,status,closure_id,closed_at,closing_members,
                    org_excluded_members,verified_at,open_trades,is_current)
                VALUES (:id,:previous,'bundle','ORG',:phase,'scope',now(),:id,repeat('a',64),'VERIFIED',
                    'closure',now(),1,0,now(),CASE WHEN :phase='FINAL' THEN 0 END,true)
                """)
                .param("id", id)
                .param("previous", previous)
                .param("phase", phase)
                .update();
    }

    void roster() {
        batch("roster", null, "ROSTER");
    }

    void origin(String id, boolean pending) {
        db.sql("""
                INSERT INTO member_origin(origin_id,source_system_id,legacy_member_id,user_id,is_first_login_pending)
                VALUES (:id,'SOURCE',:id,:id,:pending)
                """).param("id", id).param("pending", pending).update();
    }

    void member(String id, String batch, String origin) {
        db.sql("""
                INSERT INTO migration_member(member_id,migration_id,origin_id,status)
                VALUES (?,?,?,'KEEPING')
                """).params(id, batch, origin).update();
    }

    void register(String member, String origin, String result) {
        db.sql("""
                INSERT INTO transfer_request(request_id,member_id,origin_id,purpose,request_hash,batch_key,
                    attempt_no,first_sent_at,status,account_result,result_ref,responded_at,finalized_at)
                VALUES (:member,:member,:origin,'ACCOUNT',repeat('b',64),'batch',1,now(),'STORED',
                        :result,'result',now(),now())
                """)
                .param("member", member)
                .param("origin", origin)
                .param("result", result)
                .update();
    }

    void source() {
        db.sql("""
                INSERT INTO source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,
                    mapping_version,location_ref,valid_from,is_number_reused)
                VALUES ('config','ORG','SOURCE','MEMBER','1','1','location',now(),false)
                """).update();
    }
}
