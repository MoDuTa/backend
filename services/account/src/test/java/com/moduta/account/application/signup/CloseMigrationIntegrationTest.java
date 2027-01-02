package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.*;
import com.moduta.common.testsupport.IntegrationTest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@SpringBootTest
@Sql("/sql/migration/registrations.sql")
class CloseMigrationIntegrationTest {
    @Autowired
    CloseMigration close;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @MockitoSpyBean
    Clock clock;

    @MockitoBean
    PrecheckMigration precheck;

    @BeforeEach
    void open() {
        when(precheck.sourceKey(anyString(), eq("SYS"), eq("0001"))).thenReturn("c".repeat(64));
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '1 year'")
                .update();
        jdbc.sql(
                        "UPDATE migration_agency g SET retention_until=f.service_opened_at+interval '3 years' FROM tenant_followup f WHERE g.tenant_id=f.tenant_id")
                .update();
    }

    private CloseMigration.Member member(String id, String reason) {
        return new CloseMigration.Member(id, "SYS", "0001", null, reason);
    }

    private CloseMigration.Reply close(String tenant, String id, String reason) {
        return close.execute(tenant, new CloseMigration.Command("ORG", "batch", List.of(member(id, reason))))
                .members()
                .getFirst();
    }

    @Test
    @DisplayName("F-ACC-24·29 한 계정의 1년 건만 만료시키고 자동 점검과 API-ACC-93이 겹쳐도 마지막 원천만 계정을 파기한다")
    void retentionRace(@Autowired ExpireMigrations sweep) throws Exception {
        jdbc.sql("""
            UPDATE migration_source SET retention_years=1,retention_final_id='f2',
                retention_previous_id='f1',retention_source_version='v2' WHERE tenant_id='001'
            """).update();
        sweep.execute();
        var first = close("001", "001", "RETENTION_EXPIRED");
        assertThat(first.closeType()).isEqualTo("LINK_CLOSED");
        assertThat(close("002", "002", "RETENTION_EXPIRED").reason()).isEqualTo("RETENTION_NOT_EXPIRED");
        assertThat(jdbc.sql("SELECT tenant_id FROM migration_match")
                        .query(String.class)
                        .list())
                .containsExactly("002");
        jdbc.sql("""
            UPDATE migration_source SET retention_years=1,retention_final_id='f2',
                retention_previous_id='f1',retention_source_version='v2' WHERE tenant_id='002'
            """).update();
        var pair = race(
                () -> {
                    sweep.execute();
                    return close("002", "002", "RETENTION_EXPIRED");
                },
                () -> close("002", "002", "RETENTION_EXPIRED"));
        assertThat(pair.getFirst().closeType()).isEqualTo("ACCOUNT_PURGED");
        assertThat(pair.getLast()).isEqualTo(pair.getFirst());
        assertThat(close("001", "001", "RETENTION_EXPIRED")).isEqualTo(first);
        assertThat(jdbc.sql("SELECT count(*) FROM account WHERE account_id='pending'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    private CloseMigration.Reply revoke(String tenant) {
        return close(tenant, tenant, "POST_OPEN_REVOKED");
    }

    @Test
    @DisplayName("F-ACC-29 A1 서울 최초 요청과 중복을 닫고 대전 마지막 건을 파기해도 최초 결과와 동의 정리 한 건만 남는다")
    void originalResultSurvivesPurge() {
        jdbc.sql("""
                INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,first_result,
                    final_result,status,account_id,original_request_id)
                SELECT 'dup',tenant_id,migration_id,check_id,source_id,input_hash,first_result,final_result,status,account_id,request_id
                FROM migration_request WHERE request_id='001'
                """).update();
        jdbc.sql("""
                INSERT INTO first_login_application(signup_request_id,account_id,flow_id,presentation_id,input_hash,selection,status,approved_at)
                VALUES ('consent','pending','flow','presentation',repeat('a',64),'[]','APPROVED',now())
                """).update();
        jdbc.sql("UPDATE migration_request SET hold_reason='PHONE_INVALID',held_at=now() WHERE tenant_id='002'")
                .update();
        var first = close("001", "dup", "POST_OPEN_REVOKED");
        assertThat(first.closeType()).isEqualTo("LINK_CLOSED");
        assertThat(first.closedAt()).isNotNull();
        assertThat(revoke("001").closedAt()).isEqualTo(first.closedAt());
        assertThat(jdbc.sql("SELECT count(*) FROM first_login_application")
                        .query(Integer.class)
                        .single())
                .isOne();
        var last = revoke("002");
        assertThat(last.closeType()).isEqualTo("ACCOUNT_PURGED");
        assertThat(revoke("002")).isEqualTo(last);
        assertThat(close("001", "dup", "POST_OPEN_REVOKED")).isEqualTo(first);
        assertThat(revoke("001").closeType()).isEqualTo("LINK_CLOSED");
        assertThat(close("001", "001", "REVOKED").reason()).isEqualTo("REF_MISMATCH");
        for (String table : List.of("account", "citizen_profile", "first_login_application", "migration_match"))
            assertThat(jdbc.sql("SELECT count(*) FROM " + table)
                            .query(Integer.class)
                            .single())
                    .isZero();
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM migration_request WHERE account_id IS NULL AND check_id IS NULL AND input_hash IS NULL AND status='CLOSED'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
        assertThat(jdbc.sql("SELECT event_type FROM outbox_event")
                        .query(String.class)
                        .list())
                .containsExactly("EV-ACC-01");
        assertThat(jdbc.sql("SELECT payload->>'signupRequestId' FROM outbox_event")
                        .query(String.class)
                        .single())
                .isEqualTo("consent");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 10})
    @DisplayName("F-ACC-29 A1·F-ACC-36 마지막 건 파기 전후로 아이디 찾기 재발급 시각과 한국 날짜별 횟수가 같다")
    void preserveLookupQuota(int count) {
        var now = Instant.parse("2026-12-29T03:00:00Z");
        doReturn(now).when(clock).instant();
        issueLookup(now.minusSeconds(20), count);
        issueLookup(now.minusSeconds(86400), 1);
        assertThat(revoke("001").closeType()).isEqualTo("LINK_CLOSED");
        var before = lookupQuota(now);
        assertThat(before)
                .isEqualTo(new Quota(count, count == 10 ? Instant.parse("2026-12-29T15:00:00Z") : now.plusSeconds(40)));
        assertThat(revoke("002").closeType()).isEqualTo("ACCOUNT_PURGED");
        assertThat(lookupQuota(now)).isEqualTo(before);
        assertThat(jdbc.sql("""
                SELECT count(*) FROM phone_challenge WHERE account_id IS NULL AND credential_version IS NULL
                  AND binding_hash='' AND message_cipher IS NULL AND invalidated_at IS NOT NULL
                  AND used_at IS NULL AND verified_at IS NULL AND attempt_count=0
                  AND challenge_id NOT LIKE 'original-%'
                """).query(Integer.class).single()).isEqualTo(count);
        assertThat(jdbc.sql("SELECT count(*) FROM phone_challenge")
                        .query(Integer.class)
                        .single())
                .isEqualTo(count);
    }

    @Test
    @DisplayName("F-ACC-29 A1 한국 자정 전에 발급한 문자는 날짜가 바뀌어도 60초 대기가 끝나기 전까지 남는다")
    void preserveLookupAcrossMidnight(@Autowired ExpireDetachedChallenges expire) {
        var now = Instant.parse("2026-12-29T15:00:10Z");
        doReturn(now).when(clock).instant();
        issueLookup(now.minusSeconds(20), 1);
        revoke("001");
        revoke("002");
        expire.execute();
        assertThat(lookupQuota(now)).isEqualTo(new Quota(0, now.plusSeconds(40)));
        doReturn(now.plusSeconds(40)).when(clock).instant();
        expire.execute();
        expire.execute();
        assertThat(jdbc.sql("SELECT count(*) FROM phone_challenge")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-29 A1 다른 열린 건이 남으면 인증 대상 분리를 거절한다")
    void rejectPrematureDetachment() {
        issueLookup(clock.instant(), 1);
        revoke("001");
        assertThatThrownBy(() -> jdbc.sql("UPDATE phone_challenge SET account_id=NULL WHERE account_id='pending'")
                        .update())
                .hasStackTraceContaining("invalid challenge detachment");
        assertThat(jdbc.sql("SELECT message_cipher IS NOT NULL FROM phone_challenge WHERE account_id='pending'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    private void issueLookup(Instant latest, int count) {
        jdbc.sql("""
                INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,account_id,
                    credential_version,binding_hash,message_cipher,created_at,expires_at,invalidated_at,verified_at,used_at)
                SELECT 'original-' || issued,repeat('a',64),1,'FIND_ID','pending',0,repeat('b',64),
                    CASE WHEN i=0 THEN decode('01'||repeat('00',37),'hex') END,issued,issued+interval '5 minutes',
                    CASE WHEN i>1 THEN issued END,CASE WHEN i=1 THEN issued END,CASE WHEN i=1 THEN issued END
                FROM (SELECT i,cast(? AS timestamptz) - i * interval '1 minute' AS issued
                      FROM generate_series(0,?) i) s
                """).params(Timestamp.from(latest), count - 1).update();
    }

    private record Quota(int today, Instant next) {}

    private Quota lookupQuota(Instant now) {
        var zone = ZoneId.of("Asia/Seoul");
        var today = now.atZone(zone).toLocalDate();
        var start = today.atStartOfDay(zone).toInstant();
        var midnight = today.plusDays(1).atStartOfDay(zone).toInstant();
        return jdbc.sql("""
                SELECT count(*) FILTER (WHERE created_at>=?),coalesce(max(created_at)+interval '60 seconds',?)
                FROM phone_challenge WHERE phone_key=repeat('a',64) AND phone_key_version=1 AND purpose='FIND_ID'
                  AND created_at>=least(cast(? AS timestamptz),cast(? AS timestamptz))
                """)
                .params(
                        Timestamp.from(start),
                        Timestamp.from(now),
                        Timestamp.from(start),
                        Timestamp.from(now.minusSeconds(60)))
                .query((rs, n) -> {
                    var next = rs.getTimestamp(2).toInstant();
                    int total = rs.getInt(1);
                    return new Quota(total, total >= 10 && midnight.isAfter(next) ? midnight : next);
                })
                .single();
    }

    @ParameterizedTest
    @ValueSource(strings = {"REFUSED", "REVOKED", "LEGACY_LEFT"})
    @DisplayName("F-ACC-29 A1 개시 뒤 늦게 도착한 종료 확정본 제외는 이미 정상 전환한 계정의 연결만 닫는다")
    void lateExclusion(String reason) {
        transition(false);
        assertThat(revoke("001").reason()).isEqualTo("NOT_FIRST_LOGIN_PENDING");
        assertThat(close("001", "001", reason).closeType()).isEqualTo("LINK_CLOSED");
        assertThat(jdbc.sql("SELECT status FROM account").query(String.class).single())
                .isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("F-ACC-29 A1·E4 탈퇴 중, 원천 불일치, 미등록을 구분하고 보류한 건만 다시 닫는다")
    void individualResults() {
        transition(false);
        jdbc.sql("UPDATE account SET status='WITHDRAWING'").update();
        var result = close.execute(
                        "001",
                        new CloseMigration.Command(
                                "ORG",
                                "batch",
                                List.of(
                                        member("001", "REVOKED"),
                                        new CloseMigration.Member("001", "SYS", "0001", "2", "REVOKED"),
                                        member("missing", "REFUSED"))))
                .members();
        assertThat(result).extracting(CloseMigration.Reply::result).containsExactly("HELD", "REJECTED", "REJECTED");
        assertThat(result)
                .extracting(CloseMigration.Reply::reason)
                .containsExactly("WITHDRAWING", "REF_MISMATCH", "NOT_FOUND");
        assertThat(result).allSatisfy(row -> {
            assertThat(row.closeType()).isNull();
            assertThat(row.closedAt()).isNull();
        });
        jdbc.sql("UPDATE account SET status='ACTIVE'").update();
        assertThat(close("001", "001", "REVOKED").closeType()).isEqualTo("LINK_CLOSED");
    }

    @Test
    @DisplayName("F-ACC-29 A1·P2 미개시 철회와 운영 종료를 구분하고 유형 미상인 과거 건은 추정하지 않는다")
    void boundaries() {
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=NULL WHERE tenant_id='001'")
                .update();
        assertThat(revoke("001").reason()).isEqualTo("SERVICE_NOT_STARTED");
        jdbc.sql("UPDATE migration_request SET status='CLOSED',closed_at=now() WHERE tenant_id='001'")
                .update();
        assertThat(revoke("001").reason()).isEqualTo("NOT_FOUND");
        jdbc.sql("UPDATE tenant_followup SET ended_at=now() WHERE tenant_id='002'")
                .update();
        assertThatThrownBy(() -> revoke("002"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ACC_TENANT_ENDED));
    }

    @Test
    @DisplayName("F-ACC-29 A1 동시 종료 두 건은 같은 최초 시각과 유형으로 답한다")
    void concurrentRetries() throws Exception {
        var pair = race(() -> revoke("001"), () -> revoke("001"));
        assertThat(pair.getFirst().closeType()).isEqualTo("LINK_CLOSED");
        assertThat(pair.getLast()).isEqualTo(pair.getFirst());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-29 A1 · F-ACC-30·32 정상 전환이나 넘겨받기 커밋을 기다린 철회는 연결을 유지한다")
    void loginWins(boolean handoff) throws Exception {
        var pair = race(
                () -> {
                    transition(handoff);
                    return "done";
                },
                () -> revoke("001").reason());
        assertThat(pair.getLast()).isEqualTo("NOT_FIRST_LOGIN_PENDING");
        assertThat(completed()).containsExactly("001", "002");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-29 A1 · F-ACC-30·32 철회를 기다린 정상 전환과 넘겨받기는 남은 대전 건만 완료 통지 대상으로 정한다")
    void closureWins(boolean handoff) throws Exception {
        var pair = race(() -> revoke("001").closeType(), () -> {
            transition(handoff);
            return "done";
        });
        assertThat(pair.getFirst()).isEqualTo("LINK_CLOSED");
        assertThat(completed()).containsExactly("002");
    }

    @Test
    @DisplayName("F-ACC-29 E2 두 지역의 기관·이관 번호가 같아도 타 지역 요청이 섞이면 전체 거절한다")
    void mixedScope() {
        var command =
                new CloseMigration.Command("ORG", "batch", List.of(member("001", "REFUSED"), member("002", "REFUSED")));
        assertThatThrownBy(() -> close.execute("001", command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ACC_MIGRATION_SCOPE_MISMATCH));
        assertThat(jdbc.sql("SELECT count(*) FROM migration_request WHERE status='REGISTERED'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-29 A1 앞선 파기가 롤백되면 잠금 대기한 요청에서 남은 마지막 건을 다시 파기한다")
    void rollback() throws Exception {
        revoke("001");
        var pair = race(() -> revoke("002"), () -> revoke("002"), true);
        assertThat(pair.getLast().closeType()).isEqualTo("ACCOUNT_PURGED");
        assertThat(revoke("002")).isEqualTo(pair.getLast());
    }

    @Test
    @DisplayName("F-ACC-29 API-ACC-62·93 종전 요청의 회원 자료 참조 해시가 없어도 파기 전후 기관 제외 결과를 유지한다")
    void legacyRecheck(@Autowired RegisterMigration register) {
        var command = new RegisterMigration.Command(
                "ORG",
                "legacy",
                "001",
                Instant.now(),
                "1",
                "batch",
                List.of(new RegisterMigration.Member("001", "SYS", "0001", null, "legacy-ref", null)));
        for (var tenant : List.of("001", "002")) {
            revoke(tenant);
            var key = IdempotencyKey.of(
                    UUID.randomUUID().toString(),
                    new RequestActor(RequestActor.Type.SERVICE, "001.integration"),
                    new TenantId("001"),
                    Map.of());
            assertThat(register.execute(key, command).outcomes().getFirst().reason())
                    .isEqualTo("ORG_EXCLUDED");
        }
    }

    @Test
    @DisplayName("F-ACC-29 A1 마지막 건을 먼저 파기하면 대기하던 첫 로그인에서 계정과 신청을 되살리지 않는다")
    void lastClosureWins() throws Exception {
        revoke("001");
        var result = race(
                () -> revoke("002").closeType(),
                () -> jdbc.sql("SELECT account_id FROM account WHERE account_id='pending' FOR UPDATE")
                        .query(String.class)
                        .optional()
                        .orElse("absent"));
        assertThat(result).containsExactly("ACCOUNT_PURGED", "absent");
        assertThat(completed()).isEmpty();
    }

    private List<String> completed() {
        return jdbc.sql(
                        "SELECT tenant_id FROM migration_request WHERE first_login_event_id IS NOT NULL ORDER BY tenant_id")
                .query(String.class)
                .list();
    }

    // 아직 별도 API가 없는 전환은 기존 MigrationRequestTest와 같은 DB 변경 순서로 재현한다.
    private void transition(boolean handoff) {
        jdbc.sql("SELECT account_id FROM account WHERE account_id='pending' FOR UPDATE")
                .query(String.class)
                .single();
        if (handoff) {
            jdbc.sql("""
                    INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at)
                    VALUES ('member','CITIZEN','ACTIVE','existing','$argon2id$v=19$fixture',now()-interval '2 years')
                    """).update();
            jdbc.sql("UPDATE citizen_profile SET account_id='member' WHERE account_id='pending'")
                    .update();
            jdbc.sql("UPDATE migration_source SET account_id='member' WHERE account_id='pending' AND NOT is_closed")
                    .update();
            jdbc.sql("""
                    UPDATE migration_request SET account_id='member',first_login_event_id=gen_random_uuid(),
                    first_login_completed_at=clock_timestamp() WHERE account_id='pending' AND status='REGISTERED'
                    """).update();
            jdbc.sql("UPDATE migration_request SET account_id=NULL WHERE account_id='pending' AND status='CLOSED'")
                    .update();
            jdbc.sql("UPDATE migration_source SET account_id=NULL WHERE account_id='pending' AND is_closed")
                    .update();
            jdbc.sql("DELETE FROM account WHERE account_id='pending'").update();
        } else {
            jdbc.sql("""
                    UPDATE account SET status='ACTIVE',login_id='firstuser',password_hash='$argon2id$v=19$fixture',
                        joined_at=clock_timestamp() WHERE account_id='pending'
                    """).update();
            jdbc.sql("""
                    UPDATE migration_request r SET first_login_event_id=gen_random_uuid(),first_login_completed_at=a.joined_at
                    FROM account a WHERE r.account_id=a.account_id AND r.status='REGISTERED'
                    """).update();
        }
    }

    private <T> List<T> race(Supplier<T> first, Supplier<T> second) throws Exception {
        return race(first, second, false);
    }

    private <T> List<T> race(Supplier<T> first, Supplier<T> second, boolean rollback) throws Exception {
        var started = new CountDownLatch(1);
        var waiting = new CompletableFuture<Integer>();
        try (var threads = Executors.newFixedThreadPool(2)) {
            var winner = threads.submit(() -> tx.execute(s -> {
                T result = first.get();
                if (rollback) s.setRollbackOnly();
                started.countDown();
                int pid = waiting.orTimeout(10, TimeUnit.SECONDS).join();
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!jdbc.sql("SELECT pg_backend_pid()=ANY(pg_blocking_pids(?))")
                        .param(pid)
                        .query(Boolean.class)
                        .single()) {
                    if (System.nanoTime() > end) throw new AssertionError("두 번째 거래가 계정 잠금을 기다리지 않음");
                }
                return result;
            }));
            var loser = threads.submit(() -> {
                if (!started.await(10, TimeUnit.SECONDS)) return winner.get();
                return tx.execute(s -> {
                    waiting.complete(jdbc.sql("SELECT pg_backend_pid()")
                            .query(Integer.class)
                            .single());
                    return second.get();
                });
            });
            return List.of(winner.get(25, TimeUnit.SECONDS), loser.get(25, TimeUnit.SECONDS));
        }
    }
}
