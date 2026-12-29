package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import java.time.OffsetDateTime;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@SpringBootTest
@Sql("/sql/migration/registrations.sql")
class MigrationRequestTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transaction;

    @Test
    @DisplayName("F-ACC-24·29 한국 시각 2월 29일 개시는 1년·3년 뒤 2월 28일 같은 시각부터 차단한다")
    void retentionBoundary() {
        assertThat(jdbc.sql("""
            WITH input AS (SELECT timestamptz '2024-02-29 00:01:02+09' AS opened),
                 deadlines AS (SELECT opened,migration_deadline(opened,1) AS one_year,migration_deadline(opened,3) AS three_years FROM input)
            SELECT one_year=timestamptz '2025-02-28 00:01:02+09' AND three_years=timestamptz '2027-02-28 00:01:02+09'
              AND migration_link_allowed(opened,1,one_year-interval '1 microsecond')
              AND NOT migration_link_allowed(opened,1,one_year)
              AND migration_link_allowed(opened,3,one_year) AND NOT migration_link_allowed(opened,3,three_years)
              AND NOT migration_link_allowed(opened,NULL,opened) AND migration_link_allowed(NULL,1,opened)
            FROM deadlines
            """).query(Boolean.class).single()).isTrue();
    }

    @Test
    @DisplayName("F-ACC-02 시민 소셜 로그인은 가입 증표와 전화번호 인증을 만들 수 없고 정상 시민은 자체 자격이 필요하다")
    void socialIsNotASignupFlow() {
        assertThatThrownBy(() -> jdbc.sql(
                                "INSERT INTO account(account_id,role_code,status,joined_at) VALUES ('social','CITIZEN','ACTIVE',now())")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_account_citizen_login");
        assertThatThrownBy(() -> jdbc.sql("""
          INSERT INTO signup_proof(proof_hash,proof_type,status,subject_key,expires_at)
          VALUES (repeat('f',64),'SOCIAL','ISSUED',repeat('b',64),now()+interval '10 minutes')
          """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_signup_proof_proof_type");
        assertThatThrownBy(() -> jdbc.sql("""
          INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,binding_hash,message_cipher,expires_at)
          VALUES ('challenge',repeat('b',64),1,'SOCIAL',repeat('c',64),decode('01'||repeat('00',37),'hex'),now()+interval '5 minutes')
          """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_phone_challenge_purpose");
    }

    @Test
    @DisplayName("F-ACC-30 이관 회원 첫 로그인에서 대전의 유효한 등록이 서울의 만료 기한을 연장하지 않는다")
    void activationDoesNotCompleteExpiredRequests() {
        openRegions(true);
        jdbc.sql(
                        "UPDATE account SET status = 'ACTIVE', login_id='firstuser', password_hash='$argon2id$v=19$fixture', joined_at = clock_timestamp() WHERE account_id = 'pending'")
                .update();

        assertThat(complete("002")).isOne();
        assertThatThrownBy(() -> complete("001"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ineligible migration completion");
        assertThat(jdbc.sql("SELECT tenant_id FROM migration_request WHERE first_login_event_id IS NOT NULL")
                        .query(String.class)
                        .list())
                .containsExactly("002");
    }

    @Test
    @DisplayName("F-ACC-30 이관 회원 첫 로그인 확정 직후 마지막 기한이 지나도 같은 시각으로 정상 전환과 완료를 판정한다")
    void deadlinePassesAfterLockBeforeActivation() {
        transaction.executeWithoutResult(status -> {
            jdbc.sql("SELECT account_id FROM account WHERE account_id = 'pending' FOR UPDATE")
                    .query(String.class)
                    .single();
            OffsetDateTime confirmed = jdbc.sql("SELECT clock_timestamp()")
                    .query(OffsetDateTime.class)
                    .single();
            // 대전 한 건만 확정 시각에 유효하도록 기한을 고정한다. 대기나 시스템 시계 변경이 필요 없다.
            setDeadline(confirmed.plusNanos(1_000));
            assertThat(jdbc.sql(
                                    "SELECT clock_timestamp() >= retention_until FROM migration_agency WHERE tenant_id = '002'")
                            .query(Boolean.class)
                            .single())
                    .isTrue();

            assertThat(activate(confirmed)).isOne();
            assertThat(complete("002")).isOne();
            assertThat(jdbc.sql("SELECT first_login_completed_at FROM migration_request WHERE tenant_id = '002'")
                            .query(OffsetDateTime.class)
                            .single())
                    .isEqualTo(confirmed);
        });
    }

    @Test
    @DisplayName("F-ACC-30 이관 회원 첫 로그인 확정 시각을 생략하면 정상 전환을 거절한다")
    void activationRequiresDecisionTime() {
        openRegions(false);
        assertThatThrownBy(() -> jdbc.sql(
                                "UPDATE account SET status = 'ACTIVE', login_id='firstuser', password_hash='$argon2id$v=19$fixture' WHERE account_id = 'pending'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("missing first login decision time");
    }

    @Test
    @DisplayName("F-ACC-30 이관 회원 첫 로그인 확정 시각이 마지막 만료 시각과 같으면 정상 전환을 거절한다")
    void cannotActivateAtDeadline() {
        OffsetDateTime confirmed =
                jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
        setDeadline(confirmed);
        assertThatThrownBy(() -> activate(confirmed))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("no eligible first login registration");
    }

    @Test
    @DisplayName("F-ACC-30 이관 회원 첫 로그인에서 정상 전환과 다른 완료 시각을 거절한다")
    void cannotChangeDecisionTimeForCompletion() {
        openRegions(false);
        OffsetDateTime confirmed =
                jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
        assertThat(activate(confirmed)).isOne();
        assertThatThrownBy(() ->
                        jdbc.sql("""
                        UPDATE migration_request SET first_login_event_id = gen_random_uuid(),
                            first_login_completed_at = :other WHERE tenant_id = '002'
                        """).param("other", confirmed.plusSeconds(1)).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("first login time mismatch");
    }

    @Test
    @DisplayName("F-ACC-32 시민 전화번호 변경으로 넘겨받아도 만료 시각과 같은 시각에는 완료할 수 없다")
    void handoffChecksTheExactDeadline() {
        openRegions(true);
        jdbc.sql("""
                        INSERT INTO account (account_id, role_code, status, login_id, password_hash, joined_at)
                        VALUES ('member', 'CITIZEN', 'ACTIVE', 'existing', '$argon2id$v=19$fixture', now() - interval '2 years')
                        """).update();
        jdbc.sql("UPDATE citizen_profile SET account_id = 'member' WHERE account_id = 'pending'")
                .update();
        jdbc.sql("UPDATE migration_source SET account_id = 'member' WHERE account_id = 'pending'")
                .update();
        assertThatThrownBy(() -> jdbc.sql("UPDATE migration_request SET account_id = 'member' WHERE tenant_id = '002'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("missing handoff completion");
        assertThat(jdbc.sql("""
                        UPDATE migration_request SET account_id = 'member', first_login_event_id = gen_random_uuid(),
                            first_login_completed_at = clock_timestamp() WHERE tenant_id = '002'
                        """).update()).isOne();
        assertThatThrownBy(() -> jdbc.sql("""
                        UPDATE migration_request
                        SET account_id = 'member', first_login_event_id = gen_random_uuid(),
                            first_login_completed_at = (SELECT retention_until FROM migration_agency WHERE tenant_id = '001')
                        WHERE tenant_id = '001'
                        """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ineligible migration completion");
    }

    @Test
    @DisplayName("F-ACC-29 이관 회원 일괄 등록 A1에서 종료 유형을 빠뜨린 새 철회 요청은 저장하지 않는다")
    void closureRequiresType() {
        openRegions(false);
        assertThatThrownBy(() -> jdbc.sql("""
                        UPDATE migration_request SET status = 'CLOSED', close_reason = 'POST_OPEN_REVOKED',
                            closed_at = now() WHERE tenant_id = '001'
                        """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("invalid migration closure type");
    }

    @Test
    @DisplayName("F-ACC-29 이관 회원 일괄 등록 A1에서 계정을 파기해도 먼저 닫은 연결의 최초 결과가 남는다")
    void purgePreservesFirstClosure() {
        openRegions(false);
        revoke("001", "LINK_CLOSED");
        var first = closure("001");
        assertThat(first.get("closed_at")).isNotNull();
        revoke("002", "ACCOUNT_PURGED");
        jdbc.sql("""
                        UPDATE migration_request SET account_id = NULL, check_id = NULL, input_hash = NULL
                        WHERE status = 'CLOSED'
                        """).update();
        jdbc.sql("UPDATE migration_source SET account_id = NULL WHERE is_closed")
                .update();
        jdbc.sql("DELETE FROM citizen_profile WHERE account_id = 'pending'").update();
        assertThat(jdbc.sql("DELETE FROM account WHERE account_id = 'pending'").update())
                .isOne();

        assertThat(closure("001")).isEqualTo(first).containsEntry("close_type", "LINK_CLOSED");
        assertThat(closure("002")).containsEntry("close_type", "ACCOUNT_PURGED");
        assertThatThrownBy(() -> jdbc.sql("""
                        UPDATE migration_request SET close_type = 'ACCOUNT_PURGED' WHERE tenant_id = '001'
                        """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("immutable migration closure");
        assertThatThrownBy(() -> jdbc.sql("""
                        UPDATE migration_request SET closed_at = closed_at + interval '1 second' WHERE tenant_id = '001'
                        """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("immutable migration closure");
    }

    private void openRegions(boolean seoulExpired) {
        jdbc.sql("""
                        UPDATE tenant_followup SET service_opened_at = now() -
                            CASE WHEN tenant_id = '001' AND :expired THEN interval '4 years' ELSE interval '1 year' END
                        """).param("expired", seoulExpired).update();
        updateRetention();
    }

    private void updateRetention() {
        jdbc.sql("""
                        UPDATE migration_agency g SET retention_until = f.service_opened_at + interval '3 years'
                        FROM tenant_followup f WHERE f.tenant_id = g.tenant_id
                        """).update();
    }

    private void setDeadline(OffsetDateTime deadline) {
        jdbc.sql("""
                        UPDATE tenant_followup SET service_opened_at = CAST(:deadline AS timestamptz) -
                            CASE WHEN tenant_id = '001' THEN interval '4 years' ELSE interval '3 years' END
                        """).param("deadline", deadline).update();
        updateRetention();
    }

    private int activate(OffsetDateTime confirmed) {
        return jdbc.sql(
                        "UPDATE account SET status = 'ACTIVE', login_id='firstuser', password_hash='$argon2id$v=19$fixture', joined_at = :confirmed WHERE account_id = 'pending'")
                .param("confirmed", confirmed)
                .update();
    }

    private int complete(String tenantId) {
        return jdbc.sql("""
                        UPDATE migration_request r SET first_login_event_id = gen_random_uuid(), first_login_completed_at = a.joined_at
                        FROM account a WHERE r.account_id = a.account_id AND r.tenant_id = :tenant
                        """).param("tenant", tenantId).update();
    }

    private void revoke(String tenantId, String type) {
        jdbc.sql("""
                        UPDATE migration_request SET status = 'CLOSED', close_reason = 'POST_OPEN_REVOKED',
                            close_type = :type, closed_at = now()
                        WHERE tenant_id = :tenant
                        """).param("type", type).param("tenant", tenantId).update();
    }

    private Map<String, Object> closure(String tenantId) {
        return jdbc.sql("SELECT close_type, closed_at FROM migration_request WHERE tenant_id = :tenant")
                .param("tenant", tenantId)
                .query()
                .singleRow();
    }
}
