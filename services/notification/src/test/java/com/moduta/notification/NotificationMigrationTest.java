package com.moduta.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.testsupport.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-NTF-03 알림 저장 및 전송. 시험용 SQL 두 개가 V1의 알림을 넣고 제약 검증 후 보존 여부를 확인한다. */
@IntegrationTest
@SpringBootTest
class NotificationMigrationTest {
    @Test
    @DisplayName("F-NTF-03 기존 알림을 보존하고 제약 검증 후에도 직전 버전과 새 버전이 함께 쓸 수 있다")
    void preservesSecurityAlertsAcrossUpgrade(@Autowired JdbcClient jdbc) {
        assertThat(jdbc.sql("""
                            SELECT version FROM flyway_schema_history
                            WHERE success AND version IN ('1.1', '202612231130', '202612231502', '202612231502.1')
                            ORDER BY installed_rank
                            """).query(String.class).list())
                .containsExactly("1.1", "202612231130", "202612231502", "202612231502.1");
        assertThat(jdbc.sql("""
                            SELECT convalidated FROM pg_constraint
                            WHERE conrelid = 'send_request'::regclass AND conname = 'ck_send_request_security'
                            """).query(Boolean.class).single()).isTrue();

        jdbc.sql("""
                INSERT INTO send_request(request_id,source_service,kind,cause_id,target_type,target_id,
                                         occurred_at,requested_at,priority,expires_at,payload)
                SELECT action, 'ACCOUNT', 'ACCOUNT_SECURITY', action, 'APP', 'member',
                       now(), now(), 'NORMAL', now() + interval '24 hours', jsonb_build_object('action', action)
                FROM (VALUES ('LOGIN_ID_ADDED'), ('SOCIAL_UNLINKED')) AS changes(action)
                """).update();
        assertThat(jdbc.sql("""
                            SELECT payload->>'action' FROM send_request WHERE target_id='member'
                            """).query(String.class).list())
                .containsExactlyInAnyOrder("LOGIN_ID_ADDED", "SOCIAL_UNLINKED");
    }
}
