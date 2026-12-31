package com.moduta.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ITG-09·15 마감 명단과 종료 확정본, 계정 등록·철회 및 보관 기한 경계. */
@IntegrationTest
@SpringBootTest
class MemberMigrationTest {
    @Autowired
    JdbcClient db;

    @Autowired
    TransactionTemplate tx;

    private void unlinked(boolean waiting) {
        var data = new MigrationFixtures(db);
        data.tenant("1 day");
        data.roster();
        db.sql("""
        INSERT INTO member_origin(origin_id,source_system_id,legacy_member_id,is_first_login_pending)
        VALUES ('o','SOURCE','o',case when ? then true end)
        """).param(waiting).update();
        data.member("m", "roster", "o");
    }

    @Test
    @DisplayName("F-ITG-09 가입 대기는 회원번호 없이 정상 접수하고 연결 시 최초 번호를 확정한다")
    void waitingLink() {
        unlinked(true);
        db.sql("""
        INSERT INTO transfer_request(request_id,member_id,origin_id,purpose,request_hash,batch_key,attempt_no,
        first_sent_at,status,account_result,responded_at,finalized_at)
        VALUES ('req','m','o','ACCOUNT',repeat('b',64),'batch',1,now(),'STORED','WAITING',now(),now())
        """).update();
        assertThatThrownBy(() ->
                        db.sql("UPDATE transfer_request SET result_ref='fake'").update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.sql("UPDATE transfer_request SET account_result='LINKED'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.sql("UPDATE member_origin SET is_first_login_pending=false")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
        tx.executeWithoutResult(s -> {
            db.sql(
                            "UPDATE member_origin SET user_id='u',is_first_login_pending=false,first_login_source='EVENT',first_login_confirmed_at=now(),first_login_completed_at=now()")
                    .update();
            db.sql("UPDATE transfer_request SET account_result='LINKED',result_ref='u'")
                    .update();
        });
        assertThatThrownBy(
                        () -> db.sql("UPDATE member_origin SET user_id='other'").update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ITG_PASS_REQUIRED",
                "ITG_BIRTH_DATE_INVALID",
                "ITG_BIRTH_DATE_MISMATCH",
                "ITG_IDENTITY_INCOMPLETE"
            })
    @DisplayName("F-ITG-09 회원별 보류를 회원번호 없이 보존하고 원 요청 번호로 종료할 수 있다")
    void heldWithoutUser(String reason) {
        unlinked(false);
        db.sql("UPDATE migration_member SET status='HELD',hold_reason=?")
                .param(reason)
                .update();
        db.sql("""
       INSERT INTO transfer_request(request_id,member_id,origin_id,purpose,request_hash,batch_key,attempt_no,
       first_sent_at,status,reason_code,responded_at)
       VALUES ('req','m','o','ACCOUNT',repeat('b',64),'batch',1,now(),'HELD',?,now())
       """).param(reason).update();
        assertThat(db.sql("""
        INSERT INTO recovery_task(task_id,target_kind,target_ref,step_code,status,reason_code)
        VALUES ('task','MEMBER','m','ACCOUNT','PAUSED',?)
        """).param(reason).update()).isOne();
        assertThat(db.sql("""
        INSERT INTO transfer_request(request_id,member_id,origin_id,account_request_id,purpose,request_hash,
        close_reason,status,close_type,first_sent_at,attempt_no,responded_at,finalized_at)
        VALUES ('close','m','o','req','MEMBER_CLOSE',repeat('c',64),'POST_OPEN_REVOKED','STORED',
        'REQUEST_CLOSED',now(),1,now(),now())
        """).update()).isOne();
    }

    @Test
    @DisplayName("F-ITG-09 PASS 보류는 최초 연결 통지에서만 회원번호를 채운다")
    void passFirstLink() {
        unlinked(false);
        db.sql("UPDATE migration_member SET status='HELD',hold_reason='ITG_PASS_REQUIRED'")
                .update();
        db.sql("""
        INSERT INTO transfer_request(request_id,member_id,origin_id,purpose,request_hash,batch_key,attempt_no,
        first_sent_at,status,reason_code,responded_at)
        VALUES ('req','m','o','ACCOUNT',repeat('b',64),'batch',1,now(),'HELD','ITG_PASS_REQUIRED',now())
        """).update();
        tx.executeWithoutResult(s -> {
            assertThat(db.sql("""
          UPDATE member_origin SET user_id='u',is_first_login_pending=false,first_login_source='EVENT',
          first_login_confirmed_at=now(),first_login_completed_at=now()
          WHERE user_id IS NULL AND terminated_at IS NULL AND origin_id IN
           (select origin_id from transfer_request where request_id='req' and reason_code='ITG_PASS_REQUIRED')
          """).update()).isOne();
            assertThat(db.sql(
                                    "UPDATE transfer_request SET status='STORED',reason_code=NULL,account_result='LINKED',result_ref='u',finalized_at=now() WHERE request_id='req'")
                            .update())
                    .isOne();
            assertThat(db.sql("UPDATE migration_member SET status='KEEPING',hold_reason=NULL WHERE member_id='m'")
                            .update())
                    .isOne();
        });
        assertThat(db.sql("SELECT user_id FROM member_origin WHERE first_login_source='EVENT'")
                        .query(String.class)
                        .single())
                .isEqualTo("u");
        assertThatThrownBy(
                        () -> db.sql("UPDATE member_origin SET user_id='other'").update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private MigrationFixtures setup(String since) {
        var data = new MigrationFixtures(db);
        data.tenant(since);
        data.roster();
        data.origin("o", true);
        data.member("m", "roster", "o");
        return data;
    }

    @Test
    @DisplayName("F-ITG-09 검증된 마감 명단 없이 확정하거나, 확정 후 직전 판을 교체하거나 분기할 수 없다")
    void finalSequence() {
        var data = new MigrationFixtures(db);
        data.tenant("1 day");
        assertThatThrownBy(() -> data.batch("final", null, "FINAL"))
                .isInstanceOf(DataIntegrityViolationException.class);
        data.roster();
        db.sql("UPDATE migration SET status='COLLECTING'").update();
        assertThatThrownBy(() -> data.batch("final", "roster", "FINAL"))
                .isInstanceOf(DataIntegrityViolationException.class);
        db.sql("UPDATE migration SET status='VERIFIED'").update();
        data.batch("final", "roster", "FINAL");
        db.sql("UPDATE migration SET is_current=false WHERE phase='FINAL'").update();
        assertThatThrownBy(() -> data.batch("other", "roster", "FINAL"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .hasMessageContaining("uq_mig_verified_next");
        data.batch("revision", "final", "FINAL");
        assertThatThrownBy(() -> db.sql("UPDATE migration SET previous_id='roster' WHERE migration_id='revision'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .hasMessageContaining("이전 판");
    }

    private void account(String request, String member, @Nullable String previous) {
        db.sql("""
                INSERT INTO transfer_request(request_id,member_id,origin_id,purpose,request_hash,previous_id)
                VALUES (:request,:member,'o','ACCOUNT',repeat('c',64),:previous)
                """)
                .param("request", request)
                .param("member", member)
                .param("previous", previous)
                .update();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "roster,ITG_PHONE_INVALID",
        "final,ITG_PHONE_INVALID",
        "final,ITG_NAME_MISMATCH",
        "roster,ITG_BIRTH_DATE_MISMATCH"
    })
    @DisplayName("F-ITG-09 마감 명단에서 등록한 회원은 직전 판의 종전 번호 오류 또는 이름·생년월일 불일치 보류와 최초 성공 참조가 있어야 정정할 수 있다")
    void accountCorrection(String heldBatch, String reason) {
        var data = setup("1 day");
        data.register("m", "o", "CREATED");
        if (heldBatch.equals("final")) {
            data.batch("final", "roster", "FINAL");
            data.member("held", "final", "o");
            db.sql("UPDATE migration SET is_current=false WHERE migration_id='final'")
                    .update();
        }
        data.batch("revision", heldBatch, "FINAL");
        data.member("new", "revision", "o");
        assertThatThrownBy(() -> account("retry", "new", "m")).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(db.sql("""
                UPDATE migration_member SET status='HELD',hold_reason=?
                 WHERE migration_id=? AND origin_id='o'
                """).params(reason, heldBatch).update()).isOne();
        assertThatThrownBy(() -> account("retry", "new", null)).isInstanceOf(DataIntegrityViolationException.class);
        account("retry", "new", "m");
        db.sql("""
                UPDATE transfer_request SET status='STORED',attempt_no=1,batch_key='new',first_sent_at=now(),
                    responded_at=now(),finalized_at=now(),account_result='LINKED',result_ref='new'
                WHERE request_id='retry'
                """).update();
        assertThat(db.sql("SELECT account_result FROM transfer_request ORDER BY request_id")
                        .query(String.class)
                        .list())
                .containsExactly("CREATED", "LINKED");
    }

    @Test
    @DisplayName("F-ITG-09 D-ITG-54 첫 로그인 대기 중에만 회원번호 인수를 허용하고 완료 후에는 보존한다")
    void transferUserBeforeFirstLogin() {
        var data = setup("1 day");
        data.register("m", "o", "CREATED");
        assertThat(db.sql("""
                UPDATE member_origin SET user_id='successor',is_first_login_pending=false,
                    first_login_completed_at=now(),first_login_confirmed_at=now(),first_login_source='EVENT'
                 WHERE origin_id='o'
                """).update()).isOne();
        assertThatThrownBy(() -> db.sql("UPDATE member_origin SET user_id='other' WHERE origin_id='o'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .hasMessageContaining("첫 로그인 대기");
        assertThat(db.sql("SELECT user_id FROM member_origin WHERE origin_id='o' AND was_first_login_pending")
                        .query(String.class)
                        .single())
                .isEqualTo("successor");
    }

    @Test
    @DisplayName("F-ITG-09 개시 후 철회는 기존 계정 결과와 분리해 종료를 기록하고 재연결을 막는다")
    void withdrawal() {
        var data = setup("1 day");
        data.register("m", "o", "LINKED");
        assertThatThrownBy(() -> db.sql("""
                UPDATE migration_member SET transfer_refused_at=now(),status='HELD',hold_reason='ITG_TRANSFER_BLOCKED'
                """).update()).isInstanceOf(DataIntegrityViolationException.class);
        db.sql(
                        "UPDATE migration_member SET transfer_refused_at=now(),status='ENDED',ended_at=now(),end_reason='WITHDRAWN'")
                .update();
        db.sql("UPDATE member_origin SET terminated_at=now(),user_id=NULL,is_first_login_pending=NULL")
                .update();
        db.sql("""
                INSERT INTO transfer_request(request_id,member_id,origin_id,account_request_id,purpose,request_hash,
                    close_reason,status,close_type,first_sent_at,attempt_no,responded_at,finalized_at)
                VALUES ('close','m','o','m','MEMBER_CLOSE',repeat('c',64),'POST_OPEN_REVOKED','STORED',
                    'LINK_CLOSED',now(),1,now(),now())
                """).update();
        assertThat(db.sql("SELECT coalesce(account_result,close_type) FROM transfer_request WHERE status='STORED'")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("LINKED", "LINK_CLOSED");
        assertThatThrownBy(
                        () -> db.sql("UPDATE member_origin SET user_id='again'").update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() ->
                        db.sql("UPDATE member_origin SET terminated_at=NULL").update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.sql("UPDATE migration_member SET transfer_refused_at=NULL")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private int expire() {
        return db.sql("""
                UPDATE migration_member SET status='ENDED',ended_at=now(),end_reason='RETENTION_EXPIRED',hold_reason=NULL
                WHERE member_id='m' AND status<>'ENDED'
                """).update();
    }

    @Test
    @DisplayName("F-ITG-15 파기 확인 없는 종료와 하루 지난 확인을 차단하고 기한 뒤 계정 신규 등록을 거절한다")
    void recheck() {
        var data = setup("3 years 5 days");
        assertThatThrownBy(() -> data.register("m", "o", "CREATED"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(this::expire).isInstanceOf(DataIntegrityViolationException.class);
        db.sql("UPDATE member_origin SET login_checked_at=now()-interval '2 days',purge_login_verified=true")
                .update();
        assertThatThrownBy(this::expire).isInstanceOf(DataIntegrityViolationException.class);
        db.sql("UPDATE member_origin SET login_checked_at=now()").update();
        assertThat(expire()).isOne();
        assertThat(expire()).isZero();
    }

    @Test
    @DisplayName("F-ITG-15 기한 전 로그인 완료자는 재확인 시각만으로 파기할 수 없다")
    void completed() {
        setup("3 years 1 day");
        db.sql("""
                UPDATE member_origin SET is_first_login_pending=false,first_login_completed_at=now()-interval '3 days',
                    login_checked_at=now(),purge_login_verified=true
                """).update();
        assertThatThrownBy(this::expire).isInstanceOf(DataIntegrityViolationException.class);
    }

    private void beforeOpen() {
        var data = new MigrationFixtures(db);
        db.sql("""
                INSERT INTO tenant_state(status,decision_flags,applied_no,applied_at,change_no,
                    migration_scope,scope_ref,scope_org_ids,scope_confirmed_at)
                VALUES ('READY','{}',1,now(),1,'REQUIRED','scope','["ORG"]',now())
                """).update();
        data.roster();
        db.sql("INSERT INTO member_origin(origin_id,source_system_id,legacy_member_id) VALUES ('o','SOURCE','legacy')")
                .update();
        data.member("m", "roster", "o");
        account("q", "m", null);
    }

    @Test
    @DisplayName("F-ITG-15 미전송 자료는 파기 근거 확인과 함께 시도 번호·묶음 키를 유지한 채 종료한다")
    void unsent() {
        beforeOpen();
        new MigrationFixtures(db).source();
        db.sql("""
                INSERT INTO migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows)
                VALUES ('file','roster','ORG','config','MEMBER','object',repeat('d',64),1)
                """).update();
        db.sql("""
                INSERT INTO temporary_record(record_id,file_id,line_no,member_id,request_id,account_ref)
                VALUES ('record','file',1,'m','q','reference')
                """).update();
        db.sql("UPDATE tenant_state SET status='ACTIVE',service_opened_at=now()-interval '3 years 1 day'")
                .update();
        assertThatThrownBy(this::expire).isInstanceOf(DataIntegrityViolationException.class);
        tx.executeWithoutResult(status -> {
            db.sql("UPDATE member_origin SET login_checked_at=now(),purge_login_verified=true")
                    .update();
            db.sql("UPDATE transfer_request SET status='ENDED',finalized_at=now() WHERE attempt_no=0")
                    .update();
            assertThat(db.sql("DELETE FROM temporary_record WHERE member_id='m'")
                            .update())
                    .isOne();
            assertThat(expire()).isOne();
        });
        assertThat(db.sql("SELECT attempt_no=0 AND batch_key IS NULL AND status='ENDED' FROM transfer_request")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    @DisplayName("F-ITG-15 기한이 지나도 보낸 요청의 결과 조회는 허용하고 등록 재시도는 거절한다")
    void sent() {
        beforeOpen();
        db.sql("UPDATE transfer_request SET status='PROCESSING',batch_key='one',attempt_no=1,first_sent_at=now()")
                .update();
        db.sql("UPDATE tenant_state SET status='PAUSED',service_opened_at=now()-interval '3 years 1 day'")
                .update();
        assertThat(db.sql("UPDATE transfer_request SET batch_key='two'").update())
                .isOne();
        assertThatThrownBy(() -> db.sql("UPDATE transfer_request SET attempt_no=2,batch_key='three'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
        db.sql("UPDATE tenant_state SET status='ACTIVE'").update();
        assertThatThrownBy(() -> db.sql("UPDATE transfer_request SET attempt_no=2,batch_key='three'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(db.sql("SELECT attempt_no FROM transfer_request")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    private void rights() {
        db.sql("""
                INSERT INTO transfer_request(request_id,member_id,origin_id,item_id,purpose,request_hash)
                VALUES ('pass','f','o','item','PASS',repeat('d',64))
                """).update();
    }

    @ParameterizedTest
    @ValueSource(strings = {"completed", "linked", "late", "missing", "paused", "elapsed"})
    @DisplayName("F-ITG-15 D-ITG-58 기한 뒤 30일 안에 활성 상태인 기한 내 완료·기존 정상 연결만 권리 전송")
    void grace(String scenario) {
        var data = new MigrationFixtures(db);
        // 윤일을 지나면 연·일 복합 간격의 뺄셈과 덧셈이 서로 상쇄되지 않아 기한과 여유를 둔다.
        data.tenant(scenario.equals("elapsed") ? "3 years 35 days" : "3 years 1 day");
        data.roster();
        data.batch("final", "roster", "FINAL");
        data.origin("o", !scenario.equals("linked"));
        data.member("f", "final", "o");
        db.sql("""
                INSERT INTO item_origin(item_id,origin_id,kind,legacy_org_id,source_system_id,source_item_id,first_hash)
                VALUES ('item','o','PASS','ORG','SOURCE','pass',repeat('b',64))
                """).update();
        if (!scenario.equals("linked")) {
            db.sql("""
                    UPDATE member_origin SET is_first_login_pending=false,first_login_completed_at=
                    CASE WHEN :s='late' THEN now() WHEN :s='missing' THEN null ELSE now()-interval '40 days' END
                    """).param("s", scenario).update();
        }
        if (scenario.equals("paused"))
            db.sql("UPDATE tenant_state SET status='PAUSED'").update();
        if (scenario.equals("completed") || scenario.equals("linked")) {
            rights();
            assertThat(db.sql("SELECT count(*) FROM transfer_request")
                            .query(Integer.class)
                            .single())
                    .isOne();
        } else {
            assertThatThrownBy(this::rights)
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .rootCause()
                    .hasMessageContaining("권리 자료");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1})
    @DisplayName("D-ITG-58 기한 전 정정 성공만 기한 뒤 권리 전송 근거로 인정한다")
    void correctedGrace(int offset) {
        var data = new MigrationFixtures(db);
        db.sql("""
                INSERT INTO tenant_state(status,decision_flags,applied_no,applied_at,change_no,
                    migration_scope,scope_ref,scope_org_ids,scope_confirmed_at)
                VALUES ('READY','{}',1,now(),1,'REQUIRED','scope','["ORG"]',now())
                """).update();

        data.roster();
        data.origin("o", true);
        data.member("m", "roster", "o");
        data.register("m", "o", "CREATED");
        data.batch("revision", "roster", "FINAL");
        data.member("f", "revision", "o");
        db.sql("update migration_member set status='HELD',hold_reason='ITG_NAME_MISMATCH' where member_id='m'")
                .update();
        account("retry", "f", "m");
        var opened = db.sql("select now()-interval '2 days'-interval '3 years'")
                .query(java.time.OffsetDateTime.class)
                .single();
        db.sql("""
 update transfer_request set status='STORED',attempt_no=1,batch_key='new',
 first_sent_at=member_deadline('o',:opened)-interval '1 hour',
 responded_at=member_deadline('o',:opened)+make_interval(secs=>:delay),
 finalized_at=now(),account_result='LINKED',result_ref='new' where request_id='retry'
 """).param("opened", opened).param("delay", offset).update();
        db.sql("update member_origin set is_first_login_pending=false").update();
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=?")
                .param(opened)
                .update();
        db.sql("""
                INSERT INTO item_origin(item_id,origin_id,kind,legacy_org_id,source_system_id,source_item_id,first_hash)
                VALUES ('item','o','PASS','ORG','SOURCE','pass',repeat('b',64))
                """).update();

        if (offset < 0) rights();
        else
            assertThatThrownBy(this::rights)
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .rootCause()
                    .hasMessageContaining("권리 자료");
    }
}
