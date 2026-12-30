package com.moduta.account.application.signup;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.testsupport.IntegrationTest;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@SpringBootTest
@Sql("/sql/migration/member-requests.sql")
class ListMemberRequestsIntegrationTest {
    private static final String OWNER = "0193d4e7-1da0-7fa4-a501-f4c7b1632003";
    private static final String MEMBER = "0193d4e7-1da0-7fa4-a501-f4c7b1632004";

    @Autowired
    ListMemberRequests requests;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Test
    @DisplayName("F-ACC-29 P4 지역 내 여러 기관의 열린 등록 건만 반복 조회하고 등록·소유권·감사·이벤트를 변경하지 않는다")
    void readOnly() {
        var before = versions();
        for (int i = 0; i < 2; i++) {
            assertThat(requests.execute("001", OWNER))
                    .isEqualTo(new ListMemberRequests.Result(OWNER, "001", List.of("req-001A", "req-001B")));
            assertThat(requests.execute("002", OWNER).accountRequestIds()).containsExactly("req-002A");
        }
        assertThat(versions()).isEqualTo(before);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event")
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM audit_receipt")
                        .query(Long.class)
                        .single())
                .isZero();
    }

    // PostgreSQL은 같은 값으로 갱신해도 새 행 버전을 만든다.
    private List<String> versions() {
        return jdbc.sql("""
                SELECT 'request:' || request_id || ':' || xmin FROM migration_request
                UNION ALL SELECT 'source:' || source_id || ':' || xmin FROM migration_source
                UNION ALL SELECT 'account:' || account_id || ':' || xmin FROM account
                ORDER BY 1
                """).query(String.class).list();
    }

    @Test
    @DisplayName("F-ACC-29 P4 등록 뒤 이름 불일치로 보류된 건과 종료한 건은 소유자가 남아도 제외한다")
    void heldAndClosed() {
        jdbc.sql("UPDATE citizen_profile SET identity_key=repeat('e',64) WHERE account_id=?")
                .param(OWNER)
                .update();
        jdbc.sql("UPDATE migration_request SET hold_reason='NAME_MISMATCH',held_at=now() WHERE request_id='req-001A'")
                .update();
        assertThat(requests.execute("001", OWNER).accountRequestIds()).containsExactly("req-001B");

        jdbc.sql("UPDATE migration_request SET status='CLOSED',closed_at=now() WHERE request_id='req-001B'")
                .update();
        assertEmpty(OWNER);
    }

    @Test
    @DisplayName("F-ACC-29 P4 없는 회원·탈퇴한 회원·비시민·등록 건이 없는 시민은 모두 빈 목록이다")
    void emptyResults() {
        assertEmpty(MEMBER);
        jdbc.sql("""
                INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at,withdrawn_at)
                VALUES (?, 'CITIZEN','ACTIVE','existing','$argon2id$v=19$fixture',now(),NULL),
                       ('0193d4e7-1da0-7fa4-a501-f4c7b1632005','CITIZEN','WITHDRAWN',NULL,NULL,now(),now()),
                       ('0193d4e7-1da0-7fa4-a501-f4c7b1632006','ROOT','ACTIVE','root',NULL,NULL,NULL)
                """).param(MEMBER).update();
        assertEmpty(MEMBER);
        assertEmpty("0193d4e7-1da0-7fa4-a501-f4c7b1632005");
        assertEmpty("0193d4e7-1da0-7fa4-a501-f4c7b1632006");
    }

    @Test
    @DisplayName("F-ACC-29 P4 API-ACC-94 열린 등록 건이 남아 있어도 탈퇴 회원에게는 빈 목록을 반환한다")
    void withdrawnOwner() {
        assertThat(requests.execute("001", OWNER).accountRequestIds()).containsExactly("req-001A", "req-001B");

        // 탈퇴 처리와 별개로 조회 자체의 차단 조건을 검증하기 위해 계정 상태만 바꾼다.
        jdbc.sql("UPDATE account SET status='WITHDRAWN', withdrawn_at=now() WHERE account_id=?")
                .param(OWNER)
                .update();
        assertEmpty(OWNER);
    }

    private void assertEmpty(String user) {
        assertThat(requests.execute("001", user)).isEqualTo(new ListMemberRequests.Result(user, "001", List.of()));
    }

    @Test
    @DisplayName("F-ACC-29 P4 D-ACC-72 넘겨받기 커밋 전까지 기존 소유자에게만, 이후에는 새 소유자에게만 보인다")
    void transfer() {
        jdbc.sql("""
                INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at)
                VALUES (?, 'CITIZEN','ACTIVE','existing','$argon2id$v=19$fixture',now()-interval '2 years')
                """).param(MEMBER).update();
        tx.executeWithoutResult(status -> {
            jdbc.sql("UPDATE citizen_profile SET account_id=? WHERE account_id=?")
                    .params(MEMBER, OWNER)
                    .update();
            jdbc.sql("UPDATE migration_source SET account_id=? WHERE account_id=?")
                    .params(MEMBER, OWNER)
                    .update();
            jdbc.sql("""
                    UPDATE migration_request SET account_id=?,first_login_event_id=gen_random_uuid(),
                    first_login_completed_at=clock_timestamp() WHERE account_id=? AND status='REGISTERED'
                    """).params(MEMBER, OWNER).update();
            jdbc.sql("DELETE FROM account WHERE account_id=?").param(OWNER).update();
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                pool.submit(() -> {
                            assertThat(requests.execute("001", OWNER).accountRequestIds())
                                    .containsExactly("req-001A", "req-001B");
                            assertEmpty(MEMBER);
                        })
                        .get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        assertEmpty(OWNER);
        assertThat(requests.execute("001", MEMBER).accountRequestIds()).containsExactly("req-001A", "req-001B");
        assertThat(requests.execute("002", MEMBER).accountRequestIds()).containsExactly("req-002A");
    }
}
