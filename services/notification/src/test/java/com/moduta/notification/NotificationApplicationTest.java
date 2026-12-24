package com.moduta.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
@SpringBootTest
class NotificationApplicationTest {

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("자기 스키마에 테이블을 만들고 뜬다")
    void startsOnOwnSchema() {
        List<String> tables = jdbc.sql("SELECT tablename FROM pg_tables WHERE schemaname = 'central_notification'")
                .query(String.class)
                .list();

        assertThat(tables).contains("flyway_schema_history", "shedlock", "send_request");
    }

    @Test
    @DisplayName("F-NTF-03 소셜 연결과 해제를 구분하고 미등록 종류와 추가 개인정보를 거절한다")
    void accountSecurityPayload() {
        assertThat(storeSecurityChange("linked", "{\"action\":\"SOCIAL_LINKED\"}"))
                .isOne();
        assertThat(storeSecurityChange("unlinked", "{\"action\":\"SOCIAL_UNLINKED\"}"))
                .isOne();
        for (var payload : List.of(
                "{}",
                "{\"action\":\"UNKNOWN\"}",
                "{\"action\":\"SOCIAL_UNLINKED\",\"phone\":\"redacted\"}",
                "{\"action\":\"LOGIN_ID_ADDED\",\"phone\":\"redacted\"}")) {
            assertThatThrownBy(() -> storeSecurityChange("invalid", payload))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_send_request_security");
        }
    }

    @ParameterizedTest
    @CsvSource({
        "POLICY, APP, , NORMAL, 24",
        "ACCOUNT, WEB_ROLE, , NORMAL, 24",
        "ACCOUNT, APP, 001, NORMAL, 24",
        "ACCOUNT, APP, , URGENT, 24",
        "ACCOUNT, APP, , NORMAL, 23",
        "ACCOUNT, APP, , NORMAL, 25",
        "ACCOUNT, APP, , NORMAL, "
    })
    @DisplayName("F-NTF-03 소셜 해제 알림도 Account 발신, 본인 앱, 지자체 없음, 일반 우선순위, 24시간을 강제한다")
    void rejectsInvalidSecurityScope(String source, String target, String tenant, String priority, Integer hours) {
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO send_request(request_id,source_service,kind,cause_id,target_type,target_id,tenant_id,
                                                 occurred_at,requested_at,priority,expires_at,payload)
                        VALUES ('invalid', ?, 'ACCOUNT_SECURITY', 'unlink', ?, 'member', ?,
                                now(), now(), ?, now() + CAST(? AS integer) * interval '1 hour', '{"action":"SOCIAL_UNLINKED"}')
                        """)
                        .params(source, target, tenant, priority, hours)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_send_request_security");
    }

    private int storeSecurityChange(String id, String payload) {
        return jdbc.sql("""
                INSERT INTO send_request(request_id,source_service,kind,cause_id,target_type,target_id,
                                          occurred_at,requested_at,priority,expires_at,payload)
                VALUES (?, 'ACCOUNT', 'ACCOUNT_SECURITY', ?, 'APP', 'member',
                        now(), now(), 'NORMAL', now() + interval '24 hours', CAST(? AS jsonb))
                """).params(id, id, payload).update();
    }
}
