package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.jdbc.Sql;

@IntegrationTest
@SpringBootTest
@Sql("/sql/migration/registrations.sql")
class MigrationRequestTest {

    @Autowired
    JdbcClient jdbc;

    @AfterEach
    void clearRegistrations() {
        jdbc.sql("TRUNCATE account, migration_agency, migration_source, tenant_followup RESTART IDENTITY CASCADE")
                .update();
    }

    @Test
    @DisplayName("F-ACC-30 이관 회원 첫 로그인에서 대전의 유효한 등록이 서울의 만료 기한을 연장하지 않는다")
    void activationDoesNotCompleteExpiredRequests() {
        openRegions(true);
        jdbc.sql("UPDATE account SET status = 'ACTIVE' WHERE account_id = 'pending'")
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
    @DisplayName("F-ACC-32 시민 전화번호 변경으로 넘겨받아도 만료 시각과 같은 시각에는 완료할 수 없다")
    void handoffChecksTheExactDeadline() {
        openRegions(true);
        jdbc.sql("INSERT INTO account (account_id, role_code, status) VALUES ('member', 'CITIZEN', 'ACTIVE')")
                .update();
        jdbc.sql("UPDATE citizen_profile SET account_id = 'member' WHERE account_id = 'pending'")
                .update();
        jdbc.sql("UPDATE migration_source SET account_id = 'member' WHERE account_id = 'pending'")
                .update();
        jdbc.sql("UPDATE migration_request SET account_id = 'member' WHERE account_id = 'pending'")
                .update();

        assertThat(complete("002")).isOne();
        assertThatThrownBy(() -> jdbc.sql("""
                        UPDATE migration_request
                        SET first_login_event_id = gen_random_uuid(),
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
        jdbc.sql("""
                        UPDATE migration_agency g SET retention_until = f.service_opened_at + interval '3 years'
                        FROM tenant_followup f WHERE f.tenant_id = g.tenant_id
                        """).update();
    }

    private int complete(String tenantId) {
        return jdbc.sql("""
                        UPDATE migration_request SET first_login_event_id = gen_random_uuid(), first_login_completed_at = now()
                        WHERE tenant_id = :tenant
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
