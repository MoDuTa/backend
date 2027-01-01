package com.moduta.account;

import static org.assertj.core.api.Assertions.*;

import com.moduta.account.application.signup.ExpireLookupChallenges;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-24 미완료 가입·만료 자료 정리. 인증 자료의 회차별 파기와 재기동 복구 */
@IntegrationTest
@SpringBootTest
class ExpireLookupChallengesIntegrationTest {
    @Autowired
    JdbcClient db;

    @Autowired
    Flyway flyway;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    ExpireLookupChallenges expire;

    private JdbcClient owner;

    @BeforeEach
    void setup() {
        owner = JdbcClient.create(flyway.getConfiguration().getDataSource());
        db.sql("INSERT INTO account(account_id,role_code,status) VALUES ('first','CITIZEN','FIRST_LOGIN')")
                .update();
        db.sql("""
            INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,binding_hash,message_cipher,created_at,expires_at)
            SELECT purpose,repeat('a',64),1,purpose,repeat('b',64),decode('01'||repeat('ee',50),'hex'),
                now()-interval '6 minutes',now()-interval '1 minute'
            FROM unnest(ARRAY['FIND_ID','RESET','CHANGE','RECOVERY','FIRST_LOGIN','SIGNUP']) purpose
            """).update();
        db.sql("""
            INSERT INTO signup_proof(proof_hash,proof_type,status,subject_key,account_id,pending_cipher,expires_at)
            SELECT repeat(k,64),'FIRST_LOGIN','ISSUED',repeat('a',64),'first',decode('01'||repeat('ee',50),'hex'),
                now()-interval '1 minute' FROM unnest(ARRAY['b','c','d']) k
            """).update();
    }

    private int count(String from) {
        return db.sql("SELECT count(*) FROM " + from).query(Integer.class).single();
    }

    private void assertCompleted(String run) {
        assertThat(db.sql(
                                "SELECT run_id FROM cleanup_run WHERE scope_code='AUTH' AND completed_at IS NOT NULL AND remaining_count=0")
                        .query(String.class)
                        .list())
                .contains(run);
        assertThat(count("cleanup_run WHERE scope_code='AUTH' AND completed_at IS NULL"))
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-24 만료한 미확인·확인·소비·무효 요청의 설치 자료를 지우고 소비 기록과 한도를 유지한다")
    void installationCleanup() {
        db.sql("""
                INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,binding_hash,
                  message_cipher,created_at,expires_at,verified_at,used_at,invalidated_at,installation_cipher,installation_nonces)
                SELECT state,repeat('c',64),1,'RESET',repeat('d',64),
                       CASE WHEN state='waiting' THEN decode('01'||repeat('ab',50),'hex') END,
                       now()-interval '6 minutes',now()-interval '1 minute',
                       CASE WHEN state IN ('verified','used') THEN now()-interval '5 minutes' END,
                       CASE WHEN state='used' THEN now()-interval '4 minutes' END,
                       CASE WHEN state='invalid' THEN now()-interval '4 minutes' END,
                       decode('01'||repeat('dd',50),'hex'), '["synthetic"]'::jsonb
                  FROM unnest(ARRAY['waiting','verified','used','invalid']) state
                """).update();
        expire.execute();
        expire.execute();
        assertThat(count("phone_challenge WHERE installation_cipher IS NOT NULL OR installation_nonces IS NOT NULL"))
                .isZero();
        assertThat(count("phone_challenge WHERE phone_key=repeat('c',64) AND message_cipher IS NULL"))
                .isEqualTo(4);
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL")).isOne();
        assertThat(count("phone_challenge WHERE challenge_id='waiting' AND invalidated_at IS NOT NULL"))
                .isOne();
        assertThat(count("cleanup_run WHERE completed_at IS NULL")).isZero();
    }

    @Test
    @DisplayName("F-ACC-24 E2 재처리 기록이 0건이어도 실제 파기 대상이 남으면 완료하지 않는다")
    void missingRetryRecords() {
        failProofs();
        try {
            owner.sql("CREATE RULE omit_retry AS ON INSERT TO auth_cleanup_retry DO INSTEAD NOTHING")
                    .update();
            expire.execute();
            assertThat(count("signup_proof WHERE status='ISSUED'")).isEqualTo(2);
            assertThat(count("auth_cleanup_retry")).isZero();
            assertThat(count("cleanup_run WHERE completed_at IS NULL")).isOne();
        } finally {
            allowProofs();
            owner.sql("DROP RULE IF EXISTS omit_retry ON auth_cleanup_retry").update();
        }
        String run =
                db.sql("SELECT run_id FROM cleanup_run").query(String.class).single();
        expire.execute();
        assertCompleted(run);
    }

    private void failProofs() {
        owner.sql("""
            ALTER TABLE signup_proof ADD CONSTRAINT test_block_proof
            CHECK (status<>'INVALID' OR proof_hash=repeat('d',64)) NOT VALID
            """).update();
    }

    private void allowProofs() {
        owner.sql("ALTER TABLE signup_proof DROP CONSTRAINT IF EXISTS test_block_proof")
                .update();
    }

    private void assertMessages() {
        assertThat(
                        count(
                                "phone_challenge WHERE purpose<>'SIGNUP' AND message_cipher IS NULL AND invalidated_at IS NOT NULL"))
                .isEqualTo(5);
        assertThat(count("phone_challenge WHERE purpose='SIGNUP' AND message_cipher IS NOT NULL"))
                .isOne();
        assertThat(count("""
            phone_challenge WHERE phone_key=repeat('a',64) AND phone_key_version=1
                AND purpose=challenge_id AND created_at=expires_at-interval '5 minutes'
            """)).isEqualTo(6);
    }

    @Test
    @DisplayName("F-ACC-24 E2 실패 건만 기록하고 성공한 문자·확인값 파기와 발급 한도를 유지한다")
    void recoverAfterPartialFailure() {
        failProofs();
        try {
            expire.execute();
            assertMessages();
            assertThat(count("signup_proof WHERE status='INVALID' AND pending_cipher IS NULL"))
                    .isOne();
            assertThat(count("cleanup_run WHERE scope_code='AUTH' AND completed_at IS NULL AND remaining_count=2"))
                    .isOne();
            assertThat(count("""
                auth_cleanup_retry WHERE target_type='FIRST_LOGIN' AND target_hash IN (
                  SELECT encode(sha256(convert_to(run_id || ':FIRST_LOGIN:' || proof_hash,'UTF8')),'hex')
                  FROM signup_proof WHERE status='ISSUED')
                """)).isEqualTo(2);
        } finally {
            allowProofs();
        }

        String run =
                db.sql("SELECT run_id FROM cleanup_run").query(String.class).single();
        // 다음 실행 전에 하나는 갱신되고 하나는 다른 경로가 이미 처리했다.
        db.sql("UPDATE signup_proof SET expires_at=now()+interval '30 minutes' WHERE proof_hash=repeat('b',64)")
                .update();
        db.sql("UPDATE signup_proof SET status='INVALID',pending_cipher=NULL WHERE proof_hash=repeat('c',64)")
                .update();
        expire.execute();
        assertThat(
                        count(
                                "signup_proof WHERE status='ISSUED' AND pending_cipher IS NOT NULL AND proof_hash=repeat('b',64)"))
                .isOne();
        assertThat(count("auth_cleanup_retry")).isZero();
        assertCompleted(run);
    }

    @Test
    @DisplayName("F-ACC-24 E2 실패 기록 전에 중단돼도 새 작업기가 미완료 회차를 복구한다")
    void restartBeforeRecordingFailures() {
        failProofs();
        try {
            owner.sql("ALTER TABLE auth_cleanup_retry ADD CONSTRAINT test_stop_recording CHECK (false) NOT VALID")
                    .update();
            assertThatThrownBy(expire::execute).isInstanceOf(DataAccessException.class);
            assertMessages();
            assertThat(count("auth_cleanup_retry")).isZero();
            assertThat(count("cleanup_run WHERE completed_at IS NULL AND remaining_count=8"))
                    .isOne();
        } finally {
            allowProofs();
            owner.sql("ALTER TABLE auth_cleanup_retry DROP CONSTRAINT IF EXISTS test_stop_recording")
                    .update();
        }
        String run =
                db.sql("SELECT run_id FROM cleanup_run").query(String.class).single();
        new ExpireLookupChallenges(db, tx).execute();
        assertThat(count("signup_proof WHERE status='INVALID' AND pending_cipher IS NULL"))
                .isEqualTo(3);
        assertCompleted(run);
    }

    @Test
    @DisplayName("F-ACC-24 D-ACC-20 두 작업기가 중복 실행해도 AUTH 회차만 한 번 완료한다")
    void duplicate() {
        db.sql("""
            INSERT INTO cleanup_run(run_id,scope_code,cutoff_at,remaining_count)
            VALUES ('other','SIGNUP',now(),1),('previous','AUTH',now()-interval '1 hour',0)
            """).update();
        var results = ConcurrentCalls.twice(() -> {
            expire.execute();
            return true;
        });
        assertThat(results).allSatisfy(r -> assertThat(r.error()).isNull());
        expire.execute();
        assertMessages();
        assertThat(count("cleanup_run WHERE scope_code='SIGNUP' AND remaining_count=1 AND completed_at IS NULL"))
                .isOne();
        assertCompleted("previous");
        assertThat(count("cleanup_run WHERE scope_code='AUTH' AND run_id<>'previous'"))
                .isPositive();
        assertThat(count("""
            (SELECT date_trunc('hour',cutoff_at) FROM cleanup_run WHERE run_id<>'previous' AND scope_code='AUTH'
             GROUP BY 1 HAVING count(*)>1) duplicates
            """)).isZero();
        assertThat(count("auth_cleanup_retry")).isZero();
    }

    @Test
    @DisplayName("F-ACC-24 E2 잠긴 문자와 확인값은 잔존으로 남기고 회차마다 원래 기준 시각으로 판정한다")
    void lockedTargets() {
        db.sql("""
            INSERT INTO cleanup_run(run_id,scope_code,cutoff_at,remaining_count)
            SELECT 'previous','AUTH',expires_at,0 FROM phone_challenge WHERE challenge_id='RESET'
            """).update();
        db.sql("UPDATE signup_proof SET expires_at=now()-interval '1 second'").update();
        tx.executeWithoutResult(status -> {
            db.sql("SELECT 1 FROM phone_challenge WHERE challenge_id='RESET' FOR UPDATE")
                    .query(Integer.class)
                    .single();
            db.sql("SELECT 1 FROM signup_proof WHERE proof_hash=repeat('b',64) FOR UPDATE")
                    .query(Integer.class)
                    .single();
            var outcomes = ConcurrentCalls.twice(() -> {
                expire.execute();
                return true;
            });
            assertThat(outcomes).allSatisfy(r -> assertThat(r.error()).isNull());
            assertThat(count("cleanup_run WHERE completed_at IS NULL AND run_id='previous' AND remaining_count=1"))
                    .isOne();
            int opened = count("cleanup_run WHERE run_id<>'previous'");
            assertThat(opened).isPositive();
            assertThat(count("cleanup_run WHERE completed_at IS NULL AND run_id<>'previous' AND remaining_count=2"))
                    .isEqualTo(opened);
            assertThat(count("auth_cleanup_retry WHERE target_type='MESSAGE'")).isEqualTo(opened + 1);
            assertThat(count("auth_cleanup_retry WHERE target_type='FIRST_LOGIN'"))
                    .isEqualTo(opened);
        });
        expire.execute();
        assertMessages();
        assertThat(count("auth_cleanup_retry")).isZero();
        assertCompleted("previous");
    }
}
