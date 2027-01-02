package com.moduta.account;

import static com.moduta.account.domain.AccountError.*;
import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.session.*;
import com.moduta.account.application.session.dto.LoginAdminCommand;
import com.moduta.account.application.signup.*;
import com.moduta.account.application.signup.ApplyMigrationRetention.Correction;
import com.moduta.account.application.signup.ApplyMigrationRetention.EmptyRosterEvidence;
import com.moduta.account.application.staff.IssueTenantMaster;
import com.moduta.account.application.withdrawal.*;
import com.moduta.account.domain.AccountInputs;
import com.moduta.account.infra.client.*;
import com.moduta.account.infra.credential.PasswordVerifier;
import com.moduta.account.infra.migration.MigrationFiles;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.*;
import com.moduta.common.core.idempotency.*;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.event.outbox.OutboxProperties;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.user.CurrentUser;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-01 시민 전화번호 회원가입과 F-ACC-03·04·05 세션 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
class CitizenSignupIntegrationTest {
    @Autowired
    PhoneVerification phone;

    @Autowired
    StartPhoneChallenge start;

    @Autowired
    CheckSignupPhone availability;

    @Autowired
    SignupCitizen signup;

    @MockitoSpyBean
    com.moduta.common.event.outbox.Outbox outbox;

    @Autowired
    ConfirmMigrationPass confirmMigrationPass;

    @Autowired
    com.moduta.account.infra.scheduler.MigrationPassScheduler passScheduler;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    LoginCitizen login;

    @Autowired
    SessionTokens tokens;

    @Autowired
    LogoutSession logout;

    @MockitoBean
    OctomoClient octomo;

    @MockitoBean
    PolicyClient policy;

    @MockitoBean
    RentalWithdrawalClient rentalWithdrawal;

    @MockitoBean
    BillingWithdrawalClient billingWithdrawal;

    @org.springframework.test.context.DynamicPropertySource
    static void keys(org.springframework.test.context.DynamicPropertyRegistry registry) {
        AdminLoginIntegrationTest.config(registry);
        registry.add("moduta.account.signing.keys[0].valid-until", SIGNING_END::toString);
        for (long version : List.of(2L, 4L)) {
            byte[] nextKey = new byte[32];
            new java.security.SecureRandom().nextBytes(nextKey);
            registry.add(
                    "moduta.account.protection.phone.keys." + version,
                    () -> Base64.getEncoder().encodeToString(nextKey));
        }
        for (var purpose : List.of("phone", "identity", "cipher", "birth-date", "recovery", "migration")) {
            byte[] key = new byte[32];
            new java.security.SecureRandom().nextBytes(key);
            registry.add(
                    "moduta.account.protection." + purpose + ".keys.1",
                    () -> Base64.getEncoder().encodeToString(key));
        }
    }

    @Autowired
    PrecheckMigration precheck;

    @Autowired
    RegisterMigration register;

    @Autowired
    JsonMapper migrationJson;

    @org.junit.jupiter.api.io.TempDir
    Path bucket;

    private RegisterMigration.Command roster(String tenant, String name, String birth) throws Exception {
        return roster(tenant, name, birth, true);
    }

    private RegisterMigration.Command roster(String tenant, String name, String birth, boolean period)
            throws Exception {
        var properties = new MapPropertySource(
                "migration-test",
                Map.of("moduta.account.migration.root", bucket.toString(), "moduta.account.migration.bucket", "test"));
        environmentForMigration.getPropertySources().addFirst(properties);
        environmentForMigration
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "migration-intake", Map.of("moduta.account.migration.intake-enabled", true)));
        jdbc.sql("INSERT INTO tenant_followup(tenant_id,applied_no,latest_no,is_ready_confirmed) VALUES (?,1,1,true)")
                .param(tenant)
                .update();
        return rosterVersion(tenant, name, birth, "v1", "request-" + tenant, null, "batch", period);
    }

    private RegisterMigration.Command rosterVersion(
            String tenant,
            String name,
            String birth,
            String version,
            String requestId,
            @org.jspecify.annotations.Nullable String prior)
            throws Exception {
        return rosterVersion(tenant, name, birth, version, requestId, prior, "batch", true);
    }

    private RegisterMigration.Command rosterVersion(
            String tenant,
            String name,
            String birth,
            String version,
            String requestId,
            @org.jspecify.annotations.Nullable String prior,
            String migration,
            boolean period)
            throws Exception {
        String folder = tenant + "/account/members/ORG/" + version + "/B1/";
        String prefix = "s3://test/" + folder;
        Path dir = Files.createDirectories(bucket.resolve(folder));
        Files.createDirectory(dir.resolve("records"));
        String record = "records/" + UUID.randomUUID() + ".json";
        String body =
                migrationJson.writeValueAsString(new MigrationFiles.Member("SYS", "0001", null, PHONE, name, birth));
        Files.writeString(dir.resolve(record), body);
        var entry = new MigrationFiles.Entry("SYS", "0001", null, prefix + record, AccountInputs.digest(body));
        var manifest = new MigrationFiles.Manifest("ORG", version, List.of("SYS"), List.of(entry));
        Files.writeString(dir.resolve("manifest.json"), migrationJson.writeValueAsString(manifest));
        var time = Instant.now();
        var result = precheck.execute(
                tenant,
                new PrecheckMigration.Command(
                        "ORG", "legacy", "close", time, version, migration, List.of("SYS"), prefix + "manifest.json"));
        assertThat(result.duplicates()).isEmpty();
        if (period) seedKnownRetention(tenant);
        return new RegisterMigration.Command(
                "ORG",
                "legacy",
                "close",
                time,
                version,
                migration,
                List.of(new RegisterMigration.Member(requestId, "SYS", "0001", null, prefix + record, prior)));
    }

    // 기존 시나리오는 기간 수신을 마친 원천에서 시작한다. 미수신 흐름은 별도 시험한다.
    private void seedKnownRetention(String tenant) {
        jdbc.sql("""
            UPDATE migration_source SET retention_years=3,retention_final_id='f1',
                retention_previous_id='roster',retention_source_version='final-v1'
            WHERE tenant_id=? AND retention_years IS NULL AND NOT is_closed
            """).param(tenant).update();
    }

    private Path memberFile(RegisterMigration.Command c) {
        String ref = c.members().getFirst().memberDataRef();
        return bucket.resolve(ref.substring("s3://test/".length()));
    }

    private PrecheckMigration.Command precheckRequest(RegisterMigration.Command c) {
        String ref = c.members().getFirst().memberDataRef();
        return new PrecheckMigration.Command(
                c.legacyOrgId(),
                c.serviceName(),
                c.closureRef(),
                c.closureConfirmedAt(),
                c.sourceVersion(),
                c.migrationRef(),
                List.of("SYS"),
                ref.substring(0, ref.indexOf("records/")) + "manifest.json");
    }

    @Test
    @DisplayName("F-ACC-29 D-ACC-51 서울·대전의 탈퇴와 첫 로그인 토픽을 등록하고 번호 없는 종전 토픽은 제외한다")
    void regionalTopics(@Autowired OutboxProperties outboxProperties) {
        assertThat(outboxProperties.topics())
                .contains(
                        "withdrawal-confirmed-region-001",
                        "withdrawal-confirmed-region-002",
                        "first-login-completed-region-001",
                        "first-login-completed-region-002")
                .doesNotContain("withdrawal-confirmed-region", "first-login-completed-region");
    }

    @Test
    @DisplayName("F-ACC-29 접수 중지 판은 신규 검사·등록을 거절하고 기존 대기 건의 가입 연결과 재확인을 이어 간다")
    void resumeMigrationWithoutIntake() throws Exception {
        var waiting = roster("001", "테스트", BIRTH_DATE);
        var pending = roster("002", null, null);
        assertThat(submit("001", waiting).result()).isEqualTo("WAITING");
        Files.delete(memberFile(waiting));
        environmentForMigration.getPropertySources().remove("migration-intake");
        assertThatThrownBy(() -> rosterVersion("002", null, null, "v2", "new-request", null))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ACC_MIGRATION_SOURCE_UNAVAILABLE));
        assertThatThrownBy(() -> submit("002", pending))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ACC_MIGRATION_SOURCE_UNAVAILABLE));
        assertThat(jdbc.sql("SELECT count(*) FROM migration_request")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(precheck.execute("001", precheckRequest(waiting)).status()).isEqualTo("DONE");
        assertThat(submit("001", waiting).result()).isEqualTo("WAITING");
        var id = signup.execute(request()).userId();
        assertThat(submit("001", waiting).userId()).isEqualTo(id);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-29 E6 종전 검사에서 누락된 회원 참조는 원본과 목록을 모두 대조한 뒤에만 복구한다")
    void restoreLegacyMemberReference(boolean missingRequestHash) throws Exception {
        var c = roster("001", "테스트", null);
        var request = precheckRequest(c);
        var original = precheck.execute("001", request);
        if (missingRequestHash)
            jdbc.sql("UPDATE migration_check SET request_hash=NULL").update();
        jdbc.sql("UPDATE migration_match SET member_ref_hash=NULL").update();
        var file = memberFile(c);
        var content = Files.readString(file);
        Files.delete(file);
        assertThatThrownBy(() -> precheck.execute("001", request)).isInstanceOf(BusinessException.class);
        assertThat(submit("001", c).reason()).isEqualTo("DATA_REF_MISMATCH");
        Files.writeString(file, content);
        assertThat(precheck.execute("001", request)).isEqualTo(original);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        Files.delete(file);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
    }

    @Test
    @DisplayName("F-ACC-29 E6 등록 전 만료 결과는 회원 원본을 파기한 뒤에도 종료로 재확인한다")
    void expiredBeforeRegistration() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        jdbc.sql("UPDATE migration_agency SET retention_until=now() WHERE tenant_id='001'")
                .update();
        var closed = submit("001", c);
        assertThat(closed.result()).isEqualTo("CLOSED");
        assertThat(closed.reason()).isEqualTo("MIGRATION_CLOSED");
        Files.delete(memberFile(c));
        assertThat(submit("001", c)).isEqualTo(closed);
    }

    @Test
    @DisplayName("F-ACC-29 E6 회원 객체와 완료 목록을 차례로 파기해도 동일한 사전 검사 결과를 돌려준다")
    void replayPrecheckAfterDisposal() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var request = precheckRequest(c);
        var done = precheck.execute("001", request);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        Files.delete(memberFile(c));
        assertThat(precheck.execute("001", request)).isEqualTo(done);
        Files.delete(memberFile(c).getParent().resolveSibling("manifest.json"));
        assertThat(precheck.execute("001", request)).isEqualTo(done);
        var changed = new PrecheckMigration.Command(
                "ORG",
                "legacy",
                "close",
                c.closureConfirmedAt(),
                "v1",
                "batch",
                List.of("SYS"),
                request.memberDataRef().replace("/B1/", "/B2/"));
        assertThatThrownBy(() -> precheck.execute("001", changed))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ACC_MIGRATION_SCOPE_MISMATCH));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-29 E8 불일치 원본 파기 후 같은 원천의 새 판과 직전 요청을 대조해 한 번만 연결한다")
    void correctedAfterDisposal(boolean nameMismatch) throws Exception {
        var id = signup.execute(request()).userId();
        var c = roster("001", nameMismatch ? "다른이름" : "테스트", nameMismatch ? BIRTH_DATE : "2001-02-28");
        var initialKey = registrationKey("001");
        var original = register.execute(initialKey, c);
        assertThat(submit("001", c).reason()).isEqualTo(nameMismatch ? "NAME_MISMATCH" : "BIRTH_DATE_MISMATCH");
        Files.delete(memberFile(c));
        var corrected = rosterVersion("001", "테스트", BIRTH_DATE, "v2", "request-new", "request-001");
        var ref = corrected.members().getFirst().memberDataRef();
        var before = migrationState();
        var omitted = new RegisterMigration.Member("missing-prior", "SYS", "0001", null, ref + "-typo", null);
        var typo = new RegisterMigration.Member("valid-prior", "SYS", "0001", null, ref + "-typo", "request-001");
        assertThat(submit("001", batch(corrected, omitted)).reason()).isEqualTo("REQUEST_CHANGED");
        assertThat(submit("001", batch(corrected, typo)).reason()).isEqualTo("DATA_REF_MISMATCH");
        assertThat(migrationState()).isEqualTo(before);
        var wrong = batch(corrected, new RegisterMigration.Member("other", "SYS", "0001", null, ref, "other-request"));
        assertThat(submit("001", wrong).reason()).isEqualTo("REQUEST_CHANGED");
        var changed = batch(corrected, new RegisterMigration.Member("request-001", "SYS", "0001", null, ref, null));
        assertThat(submit("001", changed).reason()).isEqualTo("REQUEST_CHANGED");
        var key = registrationKey("001");
        var linked = register.execute(key, corrected).outcomes().getFirst();
        assertThat(linked.result()).isEqualTo("LINKED");
        assertThat(linked.userId()).isEqualTo(id);
        Files.delete(memberFile(corrected));
        assertThat(register.execute(key, corrected).outcomes()).containsExactly(linked);
        assertThat(submit("001", c).reason()).isEqualTo("REQUEST_CHANGED");
        assertThat(register.execute(initialKey, c)).isEqualTo(original);
        assertThat(submit("001", corrected)).isEqualTo(linked);
        assertThat(jdbc.sql("""
            SELECT first_result='HELD' AND first_reason=? AND hold_reason IS NULL AND account_id IS NULL
            FROM migration_request WHERE tenant_id='001' AND request_id='request-001'
            """)
                        .param(nameMismatch ? "NAME_MISMATCH" : "BIRTH_DATE_MISMATCH")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("SELECT previous_request_id FROM migration_request WHERE request_id='request-new'")
                        .query(String.class)
                        .single())
                .isEqualTo("request-001");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-11'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-29 E1 파기한 판의 재조회에서도 사전 검사 보류 회원과 사유를 복원한다")
    void replayProblemAfterDisposal() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        Path dir = memberFile(c)
                .getParent()
                .getParent()
                .getParent()
                .resolveSibling("v2")
                .resolve("B1");
        Files.createDirectories(dir.resolve("records"));
        var file = dir.resolve("records/" + UUID.randomUUID() + ".json");
        String prefix = "s3://test/001/account/members/ORG/v2/B1/";
        String body = migrationJson.writeValueAsString(
                new MigrationFiles.Member("SYS", "0002", "3", PHONE, "테스트", "2025-02-29"));
        Files.writeString(file, body);
        var entry = new MigrationFiles.Entry(
                "SYS", "0002", "3", prefix + "records/" + file.getFileName(), AccountInputs.digest(body));
        var manifest = new MigrationFiles.Manifest("ORG", "v2", List.of("SYS"), List.of(entry));
        Files.writeString(dir.resolve("manifest.json"), migrationJson.writeValueAsString(manifest));
        var request = new PrecheckMigration.Command(
                "ORG", "legacy", "close", Instant.now(), "v2", "batch", List.of("SYS"), prefix + "manifest.json");
        var done = precheck.execute("001", request);
        assertThat(done.duplicates())
                .containsExactly(new PrecheckMigration.Problem("SYS", "0002", "3", "BIRTH_DATE_INVALID"));
        Files.delete(file);
        Files.delete(dir.resolve("manifest.json"));
        assertThat(precheck.execute("001", request)).isEqualTo(done);
    }

    @Test
    @DisplayName("F-ACC-29 E8 다른 지자체 요청으로는 정정하지 못하며 다시 불일치하면 직전 보류만 정정한다")
    void correctOnlyLatestHold() throws Exception {
        var id = signup.execute(request()).userId();
        var first = roster("001", "다른이름", BIRTH_DATE);
        var other = roster("002", "다른이름", BIRTH_DATE);
        assertThat(submit("001", first).reason()).isEqualTo("NAME_MISMATCH");
        assertThat(submit("002", other).reason()).isEqualTo("NAME_MISMATCH");
        Files.delete(memberFile(first));
        var second = rosterVersion("001", "테스트", "2001-02-28", "v2", "second", "request-001");
        assertThat(submit("001", second).reason()).isEqualTo("BIRTH_DATE_MISMATCH");
        Files.delete(memberFile(second));
        var last = rosterVersion("001", "테스트", BIRTH_DATE, "v3", "last", "second");
        for (String invalid : List.of("request-001", "request-002")) {
            var changed = batch(
                    last,
                    new RegisterMigration.Member(
                            "last",
                            "SYS",
                            "0001",
                            null,
                            last.members().getFirst().memberDataRef(),
                            invalid));
            assertThat(submit("001", changed).reason()).isEqualTo("REQUEST_CHANGED");
        }
        assertThat(submit("001", last).userId()).isEqualTo(id);
        assertThat(submit("002", other).reason()).isEqualTo("NAME_MISMATCH");
    }

    @Autowired
    ConfigurableEnvironment environmentForMigration;

    private RegisterMigration.Command batch(RegisterMigration.Command c, RegisterMigration.Member... members) {
        return new RegisterMigration.Command(
                c.legacyOrgId(),
                c.serviceName(),
                c.closureRef(),
                c.closureConfirmedAt(),
                c.sourceVersion(),
                c.migrationRef(),
                List.of(members));
    }

    @Test
    @DisplayName("F-ACC-29 E2 API-ACC-62 원문 파기 뒤 연결·가입 대기 원등록의 참조를 맞바꿔도 최초 접수는 유지한다")
    void recheckSwappedOriginalReferences() throws Exception {
        var id = signup.execute(request()).userId();
        var c = migrationBatch("001", List.of(PHONE, "01000000002"), "테스트");
        var linked = c.members().getFirst();
        var waiting = c.members().getLast();
        var original = submitBatch("001", c);
        assertThat(original).extracting(RegisterMigration.Outcome::result).containsExactly("LINKED", "WAITING");
        assertThat(original.getFirst().userId()).isEqualTo(id);
        assertThat(original.getLast().userId()).isNull();
        assertThat(original.getLast().firstAcceptedAt()).isNotNull();
        for (var member : c.members()) Files.delete(memberFile(batch(c, member)));

        var swapped = batch(
                c,
                new RegisterMigration.Member(
                        linked.accountRequestId(), "SYS", linked.legacyMemberId(), null, waiting.memberDataRef(), null),
                new RegisterMigration.Member(
                        waiting.accountRequestId(),
                        "SYS",
                        waiting.legacyMemberId(),
                        null,
                        linked.memberDataRef(),
                        null));
        var key = registrationKey("001");
        var errors = register.execute(key, swapped);
        assertThat(errors.outcomes())
                .extracting(RegisterMigration.Outcome::result)
                .containsExactly("HELD", "HELD");
        assertThat(errors.outcomes())
                .extracting(RegisterMigration.Outcome::reason)
                .containsExactly("DATA_REF_MISMATCH", "DATA_REF_MISMATCH");
        assertThat(register.execute(key, swapped)).isEqualTo(errors);
        var rechecks = ConcurrentCalls.together(() -> submitBatch("001", swapped), () -> submitBatch("001", c));
        assertThat(rechecks.getFirst().value()).isEqualTo(errors.outcomes());
        assertThat(rechecks.getLast().value()).isEqualTo(original);
        assertThat(jdbc.sql("SELECT first_result FROM migration_request ORDER BY request_id")
                        .query(String.class)
                        .list())
                .containsExactly("LINKED", "WAITING");
        assertThat(jdbc.sql("SELECT first_result FROM migration_receipt ORDER BY request_id")
                        .query(String.class)
                        .list())
                .containsExactly("LINKED", "WAITING");
        assertThat(jdbc.sql("SELECT account_id FROM migration_source WHERE account_id IS NOT NULL")
                        .query(String.class)
                        .list())
                .containsExactly(id);
        assertThat(jdbc.sql(
                                "SELECT event_type FROM outbox_event WHERE event_type IN ('EV-ACC-11','EV-ACC-12','EV-ACC-13','EV-ACC-14')")
                        .query(String.class)
                        .list())
                .containsExactly("EV-ACC-11");
    }

    @ParameterizedTest
    @CsvSource({"PASS_REQUIRED, false", "NAME_MISMATCH, false", "PASS_REQUIRED, true", "NAME_MISMATCH, true"})
    @DisplayName("F-ACC-29 E2 API-ACC-62 최초 보류에 기존·새 번호로 잘못된 참조를 보내도 원문 파기 뒤 최초 사유를 보존한다")
    void wrongReferenceOnInitialHold(String reason, boolean newRequest) throws Exception {
        boolean pass = "PASS_REQUIRED".equals(reason);
        if (!pass) signup.execute(request());
        var c = roster("001", pass ? null : "다른이름", null);
        var original = submit("001", c);
        assertThat(original.result()).isEqualTo("HELD");
        assertThat(original.reason()).isEqualTo(reason);
        Files.delete(memberFile(c));
        var before = migrationState();
        var m = c.members().getFirst();
        var typo = batch(
                c,
                new RegisterMigration.Member(
                        newRequest ? "R3" : m.accountRequestId(),
                        "SYS",
                        m.legacyMemberId(),
                        null,
                        m.memberDataRef() + "-typo",
                        null));
        var key = registrationKey("001");
        var error = register.execute(key, typo);
        assertThat(register.execute(key, typo)).isEqualTo(error);
        assertKeyConflict(key, c);
        assertThat(migrationState()).isEqualTo(before);
        assertThat(submit("001", c)).isEqualTo(original);
        assertThat(error.outcomes().getFirst().result()).isEqualTo("HELD");
        assertThat(error.outcomes().getFirst().reason()).isEqualTo("DATA_REF_MISMATCH");
    }

    @Test
    @DisplayName("F-ACC-29 E2 API-ACC-62 연결·가입 대기에 새 번호로 참조를 맞바꾸면 두 건 모두 참조 오류이고 중복 접수는 원등록을 가리킨다")
    void wrongReferenceWithNewRequestIds() throws Exception {
        var id = signup.execute(request()).userId();
        var c = migrationBatch("001", List.of(PHONE, "01000000002"), "테스트");
        var a = c.members().getFirst();
        var b = c.members().getLast();
        var original = submitBatch("001", c);
        assertThat(original).extracting(RegisterMigration.Outcome::result).containsExactly("LINKED", "WAITING");
        assertThat(original.getFirst().userId()).isEqualTo(id);
        assertThat(original.getLast().firstAcceptedAt()).isNotNull();
        for (var member : c.members()) Files.delete(memberFile(batch(c, member)));
        var before = migrationState();
        var swapped = batch(
                c,
                new RegisterMigration.Member("R3", "SYS", a.legacyMemberId(), null, b.memberDataRef(), null),
                new RegisterMigration.Member("R4", "SYS", b.legacyMemberId(), null, a.memberDataRef(), null));
        var key = registrationKey("001");
        var errors = register.execute(key, swapped);
        assertThat(register.execute(key, swapped)).isEqualTo(errors);
        assertKeyConflict(key, c);
        assertThat(migrationState()).isEqualTo(before);
        assertThat(submitBatch("001", c)).isEqualTo(original);

        var duplicate = batch(
                c,
                new RegisterMigration.Member("R5", "SYS", a.legacyMemberId(), null, a.memberDataRef(), null),
                new RegisterMigration.Member("R6", "SYS", b.legacyMemberId(), null, b.memberDataRef(), null));
        var aliases = submitBatch("001", duplicate);
        assertThat(aliases).extracting(RegisterMigration.Outcome::result).containsExactly("LINKED", "WAITING");
        assertThat(aliases)
                .extracting(RegisterMigration.Outcome::firstRequestId)
                .containsExactly(a.accountRequestId(), b.accountRequestId());
        assertThat(aliases.getFirst().userId()).isEqualTo(id);
        assertThat(aliases.getLast().firstAcceptedAt())
                .isEqualTo(original.getLast().firstAcceptedAt());
        assertThat(submitBatch("001", duplicate)).isEqualTo(aliases);
        assertThat(errors.outcomes())
                .extracting(RegisterMigration.Outcome::result)
                .containsExactly("HELD", "HELD");
        assertThat(errors.outcomes())
                .extracting(RegisterMigration.Outcome::reason)
                .containsExactly("DATA_REF_MISMATCH", "DATA_REF_MISMATCH");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-29 E2 API-ACC-62 참조도 잘못됐지만 다른 원천의 보류 번호를 요청이나 직전 번호로 쓰면 요청 충돌이다")
    void wrongReferenceWithConflictingIds(boolean intakeEnabled) throws Exception {
        signup.execute(request());
        var c = migrationBatch("001", List.of(PHONE, "01000000002"), "테스트");
        var linked = c.members().getFirst();
        assertThat(submit("001", batch(c, linked)).result()).isEqualTo("LINKED");
        var held = roster("002", null, null);
        assertThat(submit("002", held).reason()).isEqualTo("PASS_REQUIRED");
        String otherId = held.members().getFirst().accountRequestId();
        String wrongRef = c.members().getLast().memberDataRef();
        if (!intakeEnabled) environmentForMigration.getPropertySources().remove("migration-intake");
        var before = migrationState();
        var reused = new RegisterMigration.Member(otherId, "SYS", linked.legacyMemberId(), null, wrongRef, null);
        var wrongPrior = new RegisterMigration.Member("R3", "SYS", linked.legacyMemberId(), null, wrongRef, otherId);
        var results = List.of(submit("001", batch(c, reused)), submit("001", batch(c, wrongPrior)));
        if (!intakeEnabled) {
            var fresh = new RegisterMigration.Member(
                    "R4", "SYS", c.members().getLast().legacyMemberId(), null, linked.memberDataRef(), null);
            assertThat(submit("001", batch(c, fresh)).reason()).isEqualTo("DATA_REF_MISMATCH");
        }
        assertThat(migrationState()).isEqualTo(before);
        assertThat(results).extracting(RegisterMigration.Outcome::result).containsExactly("HELD", "HELD");
        assertThat(results)
                .extracting(RegisterMigration.Outcome::reason)
                .containsExactly("REQUEST_CHANGED", "REQUEST_CHANGED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SOURCE_UNAVAILABLE", "CHECK_MISMATCH"})
    @DisplayName("F-ACC-29 E2 API-ACC-62 접수 근거만 있는 일시 보류도 새 번호의 참조 오류로 바꾸지 않는다")
    void wrongReferenceAfterTemporaryHold(String reason) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var path = memberFile(c);
        if ("SOURCE_UNAVAILABLE".equals(reason)) Files.delete(path);
        else Files.writeString(path, Files.readString(path) + " ");
        assertThat(submit("001", c).reason()).isEqualTo(reason);
        var before = migrationState();
        var typo = new RegisterMigration.Member("R2", "SYS", "0001", null, "typo", null);
        assertThat(submit("001", batch(c, typo)).reason()).isEqualTo("DATA_REF_MISMATCH");
        assertThat(migrationState()).isEqualTo(before);
        assertThat(submit("001", c).reason()).isEqualTo(reason);
    }

    private void assertKeyConflict(IdempotencyKey key, RegisterMigration.Command changed) {
        assertThatThrownBy(() -> register.execute(key, changed)).isInstanceOfSatisfying(BusinessException.class, ex -> {
            assertThat(ex.getErrorCode().getStatus()).isEqualTo(409);
            assertThat(ex.getErrorCode().name()).isEqualTo("ACC_KEY_CONFLICT");
        });
    }

    private List<?> migrationState() {
        return List.of(
                jdbc.sql("""
                        SELECT request_id,source_id,first_result,first_reason,created_at,status,account_id,hold_reason
                        FROM migration_request ORDER BY request_id
                        """).query().listOfRows(),
                jdbc.sql("""
                        SELECT request_id,source_id,first_result,first_reason,member_ref_hash,rejected_ref_hash
                        FROM migration_receipt ORDER BY request_id
                        """).query().listOfRows(),
                jdbc.sql("SELECT source_id,account_id FROM migration_source ORDER BY source_id")
                        .query()
                        .listOfRows(),
                jdbc.sql("SELECT event_id,event_type FROM outbox_event ORDER BY event_id")
                        .query()
                        .listOfRows());
    }

    @Test
    @DisplayName("F-ACC-29 E2 API-ACC-62 전화번호 중복 정정판은 직전 번호와 참조 오류를 구분하고 등록하지 않는다")
    void duplicateCorrectionReference() throws Exception {
        signup.execute(request());
        var first = migrationBatch("001", List.of(PHONE), "다른이름");
        assertThat(submit("001", first).reason()).isEqualTo("NAME_MISMATCH");
        String prior = first.members().getFirst().accountRequestId();
        var c = checkedBatch("001", List.of(PHONE, PHONE), "테스트", "v3", "batch");
        var member = c.members().getFirst();
        String source = member.legacyMemberId();
        String wrong = c.members().getLast().memberDataRef();
        var before = migrationState();
        var validRef = new RegisterMigration.Member("same-phone", "SYS", source, null, member.memberDataRef(), prior);
        assertThat(submit("001", batch(c, validRef)).reason()).isEqualTo("PHONE_DUPLICATE");
        var omitted = new RegisterMigration.Member("omitted", "SYS", source, null, wrong, null);
        var changed = new RegisterMigration.Member("changed", "SYS", source, null, wrong, "other");
        assertThat(submit("001", batch(c, omitted)).reason()).isEqualTo("REQUEST_CHANGED");
        assertThat(submit("001", batch(c, changed)).reason()).isEqualTo("REQUEST_CHANGED");
        var typo = new RegisterMigration.Member("typo", "SYS", source, null, wrong, prior);
        var held = submit("001", batch(c, typo));
        assertThat(migrationState()).isEqualTo(before);
        assertThat(held.result()).isEqualTo("HELD");
        assertThat(held.reason()).isEqualTo("DATA_REF_MISMATCH");
    }

    @ParameterizedTest
    @ValueSource(strings = {"R1", "R3"})
    @DisplayName("F-ACC-29 E2 API-ACC-62 R3 정정도 참조가 틀리면 R4는 오류 근거가 남은 R1만 참조할 수 있다")
    void repeatedReferenceError(String previous) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        String ref = c.members().getFirst().memberDataRef();
        var first = new RegisterMigration.Member("R1", "SYS", "0001", null, ref + "-wrong", null);
        assertThat(submit("001", batch(c, first)).reason()).isEqualTo("DATA_REF_MISMATCH");
        var before = migrationState();
        var retry = new RegisterMigration.Member("R3", "SYS", "0001", null, ref + "-again", "R1");
        assertThat(submit("001", batch(c, retry)).reason()).isEqualTo("DATA_REF_MISMATCH");
        assertThat(migrationState()).isEqualTo(before);
        assertThat(jdbc.sql("SELECT request_id FROM migration_receipt WHERE rejected_ref_hash IS NOT NULL")
                        .query(String.class)
                        .list())
                .containsExactly("R1");
        var corrected = new RegisterMigration.Member("R4", "SYS", "0001", null, ref, previous);
        var outcome = submit("001", batch(c, corrected));
        if ("R3".equals(previous)) {
            assertThat(outcome.result()).isEqualTo("HELD");
            assertThat(outcome.reason()).isEqualTo("REQUEST_CHANGED");
            assertThat(migrationState()).isEqualTo(before);
        } else {
            assertThat(outcome.result()).isEqualTo("WAITING");
            assertThat(jdbc.sql("SELECT previous_request_id FROM migration_request WHERE request_id='R4'")
                            .query(String.class)
                            .single())
                    .isEqualTo("R1");
        }
    }

    @Test
    @DisplayName("F-ACC-29 E2 API-ACC-62 미등록 참조 오류 번호는 본인만 정정에 쓰고 다른 원천에서 재사용하지 못한다")
    void wrongReferenceWithPriorEvidence() throws Exception {
        signup.execute(request());
        var c = migrationBatch("001", List.of(PHONE, "01000000002"), "테스트");
        var a = c.members().getFirst();
        var b = c.members().getLast();
        assertThat(submit("001", batch(c, a)).result()).isEqualTo("LINKED");
        var typo = new RegisterMigration.Member(
                b.accountRequestId(), "SYS", b.legacyMemberId(), null, a.memberDataRef(), null);
        assertThat(submit("001", batch(c, typo)).reason()).isEqualTo("DATA_REF_MISMATCH");
        var before = migrationState();
        var reused = new RegisterMigration.Member(
                b.accountRequestId(), "SYS", a.legacyMemberId(), null, b.memberDataRef(), null);
        var wrongPrior = new RegisterMigration.Member(
                "R3", "SYS", b.legacyMemberId(), null, a.memberDataRef(), a.accountRequestId());
        var ownPrior = new RegisterMigration.Member(
                "R4", "SYS", b.legacyMemberId(), null, a.memberDataRef(), b.accountRequestId());
        assertThat(submit("001", batch(c, reused)).reason()).isEqualTo("REQUEST_CHANGED");
        assertThat(submit("001", batch(c, wrongPrior)).reason()).isEqualTo("REQUEST_CHANGED");
        assertThat(submit("001", batch(c, ownPrior)).reason()).isEqualTo("DATA_REF_MISMATCH");
        assertThat(migrationState()).isEqualTo(before);
        var correction = new RegisterMigration.Member(
                "R5", "SYS", b.legacyMemberId(), null, b.memberDataRef(), b.accountRequestId());
        assertThat(submit("001", batch(c, correction)).result()).isEqualTo("WAITING");
        var alias = new RegisterMigration.Member(
                "R7", "SYS", b.legacyMemberId(), null, b.memberDataRef(), b.accountRequestId());
        assertThat(submit("001", batch(c, alias)).firstRequestId()).isEqualTo("R5");
        var after = migrationState();
        var duplicate = new RegisterMigration.Member(
                "R6", "SYS", b.legacyMemberId(), null, a.memberDataRef(), b.accountRequestId());
        assertThat(submit("001", batch(c, duplicate)).reason()).isEqualTo("DATA_REF_MISMATCH");
        for (String id : List.of("R7", "R8")) {
            var omitted = new RegisterMigration.Member(id, "SYS", b.legacyMemberId(), null, a.memberDataRef(), null);
            assertThat(submit("001", batch(c, omitted)).reason()).isEqualTo("REQUEST_CHANGED");
        }
        assertThat(submit("001", batch(c, typo)).reason()).isEqualTo("DATA_REF_MISMATCH");
        assertThat(migrationState()).isEqualTo(after);
    }

    @Test
    @DisplayName("F-ACC-29 E2 API-ACC-62 자료 참조와 함께 원천이나 직전 번호가 달라지면 요청 충돌이다")
    void conflictingRequestWithWrongReference() throws Exception {
        var c = migrationBatch("001", List.of(PHONE, "01000000002"), "테스트");
        var a = c.members().getFirst();
        var b = c.members().getLast();
        assertThat(submit("001", batch(c, a)).result()).isEqualTo("WAITING");
        var conflict = new RegisterMigration.Member(
                a.accountRequestId(), "SYS", b.legacyMemberId(), null, a.memberDataRef(), null);
        assertThat(submit("001", batch(c, conflict)).reason()).isEqualTo("REQUEST_CHANGED");
        var changedPrior = new RegisterMigration.Member(
                a.accountRequestId(), "SYS", a.legacyMemberId(), null, b.memberDataRef(), b.accountRequestId());
        assertThat(submit("001", batch(c, changedPrior)).reason()).isEqualTo("REQUEST_CHANGED");
        assertThat(submit("001", batch(c, b)).result()).isEqualTo("WAITING");
    }

    @Test
    @DisplayName("F-ACC-29 E2 API-ACC-62 K3 본인의 직전 참조 오류만 정정하고 파기 뒤 재시도해도 한 번만 접수한다")
    void correctSwappedReferences() throws Exception {
        var c = migrationBatch("001", List.of(PHONE, "01000000002"), "테스트");
        var a = c.members().getFirst();
        var b = c.members().getLast();
        var swapped = batch(
                c,
                new RegisterMigration.Member(
                        a.accountRequestId(), "SYS", a.legacyMemberId(), null, b.memberDataRef(), null),
                new RegisterMigration.Member(
                        b.accountRequestId(), "SYS", b.legacyMemberId(), null, a.memberDataRef(), null));
        var k1 = registrationKey("001");
        var errors = register.execute(k1, swapped);
        assertThat(errors.outcomes())
                .extracting(RegisterMigration.Outcome::reason)
                .containsExactly("DATA_REF_MISMATCH", "DATA_REF_MISMATCH");
        assertThat(submit("001", c).reason()).isEqualTo("REQUEST_CHANGED");
        var corrected = batch(
                c,
                new RegisterMigration.Member(
                        "R3", "SYS", a.legacyMemberId(), null, a.memberDataRef(), a.accountRequestId()),
                new RegisterMigration.Member(
                        "R4", "SYS", b.legacyMemberId(), null, b.memberDataRef(), b.accountRequestId()));
        var manifest = memberFile(c).getParent().getParent().resolve("manifest.json");
        String original = Files.readString(manifest);
        Files.writeString(manifest, original.replace(b.legacyMemberId(), "replaced"));
        assertThat(submit("001", corrected).reason()).isEqualTo("CHECK_MISMATCH");
        Files.writeString(manifest, original);
        var other = memberFile(batch(c, b));
        var otherBytes = Files.readString(other);
        Files.writeString(other, otherBytes + " ");
        assertThat(submit("001", batch(c, corrected.members().getFirst())).reason())
                .isEqualTo("CHECK_MISMATCH");
        Files.writeString(other, otherBytes);
        var bytes = Files.readString(memberFile(c));
        Files.writeString(memberFile(c), bytes + " ");
        assertThat(submit("001", batch(c, corrected.members().getFirst())).reason())
                .isEqualTo("CHECK_MISMATCH");
        Files.writeString(memberFile(c), bytes);
        var k3 = registrationKey("001");
        var accepted = register.execute(k3, corrected);
        assertThat(accepted.outcomes())
                .extracting(RegisterMigration.Outcome::result)
                .containsExactly("WAITING", "WAITING");
        for (var member : c.members()) Files.delete(memberFile(batch(c, member)));
        assertThat(register.execute(k3, corrected)).isEqualTo(accepted);
        assertThat(register.execute(k1, swapped)).isEqualTo(errors);
        assertThat(submitBatch("001", swapped)).isEqualTo(errors.outcomes());
        assertThat(submitBatch("001", corrected)).isEqualTo(accepted.outcomes());
        assertThat(jdbc.sql(
                                "SELECT previous_request_id FROM migration_request WHERE status='WAITING' ORDER BY request_id")
                        .query(String.class)
                        .list())
                .containsExactly(a.accountRequestId(), b.accountRequestId());
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-11','EV-ACC-12','EV-ACC-13')")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-29 E2 K3 명단에 없는 참조 오타도 접수·인수 없이 기록하고 자기 참조로만 한 번 정정한다")
    void correctMistypedReference() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var a = c.members().getFirst();
        var typo = batch(
                c,
                new RegisterMigration.Member(
                        a.accountRequestId(), "SYS", a.legacyMemberId(), null, a.memberDataRef() + "-typo", null));
        var held = submit("001", typo);
        assertThat(held.reason()).isEqualTo("DATA_REF_MISMATCH");
        assertThat(held.firstAcceptedAt()).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM migration_request")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT migration_handover_result('001','batch','request-001')")
                        .query(String.class)
                        .single())
                .isEqualTo("HELD");
        var corrected = batch(
                c,
                new RegisterMigration.Member(
                        "R3", "SYS", a.legacyMemberId(), null, a.memberDataRef(), a.accountRequestId()));
        var results = ConcurrentCalls.twice(() -> submit("001", corrected));
        for (var result : results) assertThat(result.value().result()).isEqualTo("WAITING");
        assertThat(jdbc.sql("SELECT request_id FROM migration_request WHERE status='WAITING'")
                        .query(String.class)
                        .list())
                .containsExactly("R3");
        assertThat(jdbc.sql("SELECT migration_handover_result('001','batch','request-001')")
                        .query(String.class)
                        .single())
                .isEqualTo("HELD");
        assertThat(submit("001", typo)).isEqualTo(held);
    }

    @Test
    @DisplayName("F-ACC-29 E2 K3 과거 오류 근거가 없거나 직전 번호가 다르면 보류하고 철회·만료 뒤에는 정정하지 않는다")
    void correctMissingOrClosedReference(@Autowired CloseMigration close) throws Exception {
        var c = migrationBatch("001", List.of(PHONE, "01000000002"), "테스트");
        var a = c.members().getFirst();
        var b = c.members().getLast();
        var corrected = batch(
                c,
                new RegisterMigration.Member(
                        "R3", "SYS", a.legacyMemberId(), null, a.memberDataRef(), a.accountRequestId()));
        assertThat(submit("001", corrected).reason()).isEqualTo("REQUEST_CHANGED");
        var error = batch(
                c,
                new RegisterMigration.Member(
                        a.accountRequestId(), "SYS", a.legacyMemberId(), null, b.memberDataRef(), null));
        assertThat(submit("001", error).reason()).isEqualTo("DATA_REF_MISMATCH");
        var closure = new CloseMigration.Member(a.accountRequestId(), "SYS", a.legacyMemberId(), null, "REFUSED");
        assertThat(close.execute("001", new CloseMigration.Command("ORG", "batch", List.of(closure)))
                        .members()
                        .getFirst()
                        .closeType())
                .isEqualTo("REQUEST_CLOSED");
        assertThat(submit("001", corrected).result()).isEqualTo("CLOSED");
        jdbc.sql("UPDATE migration_agency SET retention_until=now()").update();
        assertThat(submit("001", batch(c, b)).result()).isEqualTo("CLOSED");
        assertThat(jdbc.sql("SELECT count(*) FROM migration_request WHERE status IN ('WAITING','REGISTERED')")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-29 E2 API-ACC-62 같은 판에서 두 회원 참조를 바꾼 묶음은 재시도해도 둘 다 보류하고 기존 연결을 유지한다")
    void swappedMemberReferences(@Autowired MockMvc mvc) throws Exception {
        var id = signup.execute(request()).userId();
        var c = migrationBatch("001", List.of(PHONE, "01000000002", "01000000003"), "테스트");
        var success = batch(c, c.members().getFirst());
        assertThat(submit("001", success).userId()).isEqualTo(id);
        var a = c.members().get(1);
        var b = c.members().get(2);
        var swapped = batch(
                c,
                new RegisterMigration.Member(
                        a.accountRequestId(), "SYS", a.legacyMemberId(), null, b.memberDataRef(), null),
                new RegisterMigration.Member(
                        b.accountRequestId(), "SYS", b.legacyMemberId(), null, a.memberDataRef(), null));
        var caller = fromService(com.moduta.common.core.service.ServiceModule.INTEGRATION, new TenantId("001"));
        String url = "/internal/account/migrations/members";
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(url)
                            .with(caller.idempotencyKey("swapped"))
                            .contentType("application/json")
                            .content(migrationJson.writeValueAsBytes(swapped)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.members.length()").value(2))
                    .andExpect(jsonPath("$.data.members[0].result").value("HELD"))
                    .andExpect(jsonPath("$.data.members[0].reason").value("DATA_REF_MISMATCH"))
                    .andExpect(jsonPath("$.data.members[1].result").value("HELD"))
                    .andExpect(jsonPath("$.data.members[1].reason").value("DATA_REF_MISMATCH"));
        }
        mvc.perform(post(url)
                        .with(caller.idempotencyKey("swapped"))
                        .contentType("application/json")
                        .content(migrationJson.writeValueAsBytes(batch(c, a, b))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_KEY_CONFLICT"));
        var unrelated = batch(
                c,
                new RegisterMigration.Member(
                        "correction", "SYS", a.legacyMemberId(), null, a.memberDataRef(), b.accountRequestId()));
        assertThat(submit("001", unrelated).reason()).isEqualTo("REQUEST_CHANGED");
        assertThat(submit("001", success).userId()).isEqualTo(id);
        assertThat(jdbc.sql("SELECT request_id FROM migration_request WHERE tenant_id='001'")
                        .query(String.class)
                        .list())
                .containsExactly(c.members().getFirst().accountRequestId());
        assertThat(jdbc.sql("SELECT account_id FROM migration_source WHERE tenant_id='001' AND account_id IS NOT NULL")
                        .query(String.class)
                        .list())
                .containsExactly(id);
        assertThat(jdbc.sql(
                                "SELECT event_type FROM outbox_event WHERE event_type IN ('EV-ACC-11','EV-ACC-12','EV-ACC-13','EV-ACC-14')")
                        .query(String.class)
                        .list())
                .containsExactly("EV-ACC-11");
    }

    @Test
    @DisplayName("F-ACC-29 API-ACC-62 가입 대기 후 불일치만 최초 접수 번호를 함께 돌려준다")
    void firstRequestIdAfterSignupMismatch() throws Exception {
        var c = roster("001", "테스트", "2001-02-28");
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        signup.execute(request());
        var held = submit("001", c);
        assertThat(held.result()).isEqualTo("HELD");
        assertThat(held.reason()).isEqualTo("BIRTH_DATE_MISMATCH");
        assertThat(held.firstRequestId()).isEqualTo("request-001");
        var second = roster("002", "다른이름", BIRTH_DATE);
        assertThat(submit("002", second).firstRequestId()).isNull();
        var retry = submit("002", second);
        assertThat(retry.reason()).isEqualTo("NAME_MISMATCH");
        assertThat(retry.firstRequestId()).isNull();
        assertThat(signupHolds()).containsExactly("001:request-001:BIRTH_DATE_MISMATCH");
    }

    @Test
    @DisplayName("F-ACC-29 API-ACC-61 인원 수가 같아도 같은 판의 회원을 교체할 수 없다")
    void rejectReplacedMemberInSameSnapshot() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var ref = c.members().getFirst().memberDataRef();
        var manifest = "001/account/members/ORG/v1/B1/manifest.json";
        var body = migrationJson.writeValueAsString(
                new MigrationFiles.Member("SYS", "0002", null, PHONE, "테스트", BIRTH_DATE));
        Files.writeString(bucket.resolve(ref.substring("s3://test/".length())), body);
        var entry = new MigrationFiles.Entry("SYS", "0002", null, ref, AccountInputs.digest(body));
        Files.writeString(
                bucket.resolve(manifest),
                migrationJson.writeValueAsString(
                        new MigrationFiles.Manifest("ORG", "v1", List.of("SYS"), List.of(entry))));
        var changed = new PrecheckMigration.Command(
                "ORG",
                "legacy",
                "close",
                c.closureConfirmedAt(),
                "v1",
                "batch",
                List.of("SYS"),
                "s3://test/" + manifest);
        assertThatThrownBy(() -> precheck.execute("001", changed)).isInstanceOf(BusinessException.class);
        assertThat(jdbc.sql("SELECT count(*) FROM migration_match")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-29·01 검사 후 또는 가입 대기 중 번호 키가 교체돼도 검증 후 연결한다")
    void rotatePhoneKeyBeforeMigrationLink(boolean waiting) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        if (waiting) assertThat(submit("001", c).result()).isEqualTo("WAITING");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> rotatePhoneKey());
        if (!waiting) assertThat(submit("001", c).result()).isEqualTo("WAITING");
        var user = signup.execute(request()).userId();
        assertThat(submit("001", c).userId()).isEqualTo(user);
        assertThat(jdbc.sql("SELECT phone_key_version FROM migration_match")
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);
    }

    @Test
    @DisplayName("F-ACC-29 이전 대조값의 검증 실패는 대기나 연결로 저장하지 않는다")
    void rejectUnverifiedMigrationKeys() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        jdbc.sql("UPDATE migration_match SET identity_key=repeat('0',64)").update();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> rotatePhoneKey());
        assertThat(submit("001", c).reason()).isEqualTo("SOURCE_UNAVAILABLE");
        assertThat(jdbc.sql("SELECT count(*) FROM migration_request")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-29 개시를 뒤늦게 확인해도 대기 건과 미접수 건의 기한은 최초 개시 기준이다")
    void applyRetentionWhenRegionOpens() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var second = roster("002", "테스트", BIRTH_DATE);
        submit("001", c);
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now() - interval '1 day'")
                .update();
        assertThat(submit("002", second).result()).isEqualTo("WAITING");
        var user = signup.execute(request()).userId();
        assertThat(submit("001", c).userId()).isEqualTo(user);
        assertThat(jdbc.sql("""
                SELECT count(*) FROM migration_agency JOIN tenant_followup USING(tenant_id)
                WHERE retention_until=service_opened_at+interval '3 years'
                """).query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-29 타 지역 요청 번호와 충돌해도 연결과 원천 저장은 해당 회원만 취소한다")
    void isolateMigrationRequestIdConflict() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        submit("001", c);
        signup.execute(request());
        var second = roster("002", "테스트", BIRTH_DATE);
        var m = second.members().getFirst();
        var conflict = new RegisterMigration.Member("request-001", "SYS", "0001", null, m.memberDataRef(), null);
        assertThat(submit("002", batch(second, conflict)).reason()).isEqualTo("REQUEST_CHANGED");
        assertThat(jdbc.sql(
                                "SELECT account_id IS NULL AND phone_cipher IS NULL FROM migration_source WHERE tenant_id='002'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(submit("002", second).result()).isEqualTo("LINKED");
    }

    @Test
    @DisplayName("F-ACC-29 준비 미확인은 종료로 확정하지 않고 복구 후 다시 받는다")
    void unconfirmedRegionCanRetry() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        jdbc.sql("UPDATE tenant_followup SET is_ready_confirmed=false").update();
        assertThat(submit("001", c).reason()).isEqualTo("SOURCE_UNAVAILABLE");
        jdbc.sql("UPDATE tenant_followup SET is_ready_confirmed=true").update();
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
    }

    @Test
    @DisplayName("F-ACC-29 E8 가입 대기 뒤 기관 권리 확인과 본인 대조가 일치할 때만 경합 중 한 번 연결한다")
    void correctAfterSignupWithOwnership() throws Exception {
        var first = roster("001", "다른이름", BIRTH_DATE);
        var accepted = submit("001", first);
        Files.delete(memberFile(first));
        var id = signup.execute(request()).userId();
        var held = submit("001", first);
        assertThat(held.reason()).isEqualTo("NAME_MISMATCH");
        var corrected = rosterVersion("001", "테스트", BIRTH_DATE, "v2", "corrected", "request-001");
        var signing = new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048).generate();
        var inbox = Files.createDirectories(bucket.resolve("support/001"));
        var properties = environmentForMigration.getPropertySources();
        properties.addFirst(new MapPropertySource(
                "migration-support-test",
                Map.of(
                        "moduta.account.migration.support-inbox",
                                inbox.getParent().toString(),
                        "moduta.account.migration.support-public-jwk",
                                signing.toPublicJWK().toJSONString())));
        try {
            for (String subject : List.of("wrong-owner", "missing-right", Objects.requireNonNull(id))) {
                var claims = new com.nimbusds.jwt.JWTClaimsSet.Builder()
                        .issuer("moduta-support")
                        .audience("account-migration")
                        .subject("missing-right".equals(subject) ? id : subject)
                        .jwtID("right-1")
                        .issueTime(Date.from(Instant.now()))
                        .expirationTime(Date.from(Instant.now().plusSeconds(180)))
                        .claim("tenantId", "001")
                        .claim("accountRequestId", "request-001")
                        .claim("passVerified", true)
                        .claim("ownershipVerified", !"missing-right".equals(subject))
                        .build();
                var proof = new com.nimbusds.jwt.SignedJWT(
                        new com.nimbusds.jose.JWSHeader(com.nimbusds.jose.JWSAlgorithm.RS256), claims);
                proof.sign(new com.nimbusds.jose.crypto.RSASSASigner(signing));
                Files.writeString(inbox.resolve(AccountInputs.digest("request-001") + ".jwt"), proof.serialize());
                if (!subject.equals(id)) {
                    assertThat(submit("001", corrected).reason()).isEqualTo("REQUEST_CHANGED");
                    assertThat(submit("001", first)).isEqualTo(held);
                }
            }
            var start = jdbc.sql("SELECT clock_timestamp()")
                    .query(java.sql.Timestamp.class)
                    .single()
                    .toInstant();
            var results = ConcurrentCalls.twice(() -> submit("001", corrected));
            for (var result : results) {
                assertThat(result.error()).isNull();
                assertThat(result.value().result()).isEqualTo("LINKED");
                assertThat(result.value().userId()).isEqualTo(id);
                assertThat(result.value().firstRequestId()).isEqualTo("request-001");
                assertThat(result.value().firstLoginCompletedAt()).isAfterOrEqualTo(start);
                assertThat(result.value().firstAcceptedAt()).isEqualTo(accepted.firstAcceptedAt());
            }
            Files.delete(memberFile(corrected));
            assertThat(submit("001", corrected)).isEqualTo(results.getFirst().value());
            assertThat(submit("001", first).firstLoginCompletedAt())
                    .isEqualTo(results.getFirst().value().firstLoginCompletedAt());
            assertThat(jdbc.sql(
                                    "SELECT event_type FROM outbox_event WHERE event_type IN ('EV-ACC-12','EV-ACC-13','EV-ACC-14')")
                            .query(String.class)
                            .list())
                    .containsExactlyInAnyOrder("EV-ACC-12", "EV-ACC-14");
        } finally {
            properties.remove("migration-support-test");
        }
    }

    @Test
    @DisplayName("F-ACC-29 E8 가입 대기 뒤 보류된 회원은 미등록 정정으로 연결할 수 없다")
    void blockMigrationCorrectionAfterSignup() throws Exception {
        var c = roster("001", "다른이름", BIRTH_DATE);
        var key = registrationKey("001");
        var accepted = register.execute(key, c).outcomes().getFirst();
        assertThat(accepted.result()).isEqualTo("WAITING");
        assertThat(accepted.firstAcceptedAt()).isNotNull();
        Files.delete(memberFile(c));
        signup.execute(request());
        var held = submit("001", c);
        assertThat(held.firstRequestId()).isEqualTo("request-001");
        assertThat(held.firstAcceptedAt()).isEqualTo(accepted.firstAcceptedAt());
        assertThat(held.reason()).isEqualTo("NAME_MISMATCH");
        assertThat(held.userId()).isNull();
        assertThat(held.firstLoginCompletedAt()).isNull();
        var corrected = rosterVersion("001", "테스트", BIRTH_DATE, "v2", "new-request", "request-001");
        var correctionKey = registrationKey("001");
        for (int i = 0; i < 2; i++) {
            assertThat(register.execute(correctionKey, corrected)
                            .outcomes()
                            .getFirst()
                            .reason())
                    .isEqualTo("REQUEST_CHANGED");
        }
        assertThat(register.execute(key, c).outcomes()).containsExactly(accepted);
        assertThat(submit("001", c)).isEqualTo(held);
        assertThat(signupHolds()).containsExactly("001:request-001:NAME_MISMATCH");
        assertThat(jdbc.sql(
                                "SELECT event_type FROM outbox_event WHERE event_type IN ('EV-ACC-11','EV-ACC-12','EV-ACC-13')")
                        .query(String.class)
                        .list())
                .isEmpty();
        assertThat(jdbc.sql("SELECT account_id IS NULL FROM migration_source WHERE tenant_id='001'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("SELECT count(*) FROM migration_request")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-29 E6 회원 파일 파기 후 기한이 지난 대기와 PASS 보류는 종료로 재확인한다")
    void expiredMigrationRecheck() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var pass = roster("002", null, null);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        assertThat(submit("002", pass).reason()).isEqualTo("PASS_REQUIRED");
        Files.delete(memberFile(c));
        Files.delete(memberFile(pass));
        jdbc.sql("UPDATE migration_agency SET retention_until=now()").update();
        assertThat(submit("001", c).result()).isEqualTo("CLOSED");
        assertThat(submit("002", pass).reason()).isEqualTo("MIGRATION_CLOSED");
        assertThat(submit("001", c).reason()).isEqualTo("MIGRATION_CLOSED");
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM migration_request WHERE status='CLOSED' AND first_login_completed_at IS NULL")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-29 E6 같은 원천에 새 번호로 재요청해도 만료된 최초 대기·보류만 닫는다")
    void expireOriginalRequest(boolean pass) throws Exception {
        var c = roster("001", pass ? null : "테스트", null);
        assertThat(submit("001", c).result()).isEqualTo(pass ? "HELD" : "WAITING");
        Files.delete(memberFile(c));
        jdbc.sql("UPDATE migration_agency SET retention_until=now()").update();
        var ref = c.members().getFirst().memberDataRef();
        var changed = batch(c, new RegisterMigration.Member("second", "SYS", "0001", null, ref, "wrong"));
        assertThat(submit("001", changed).reason()).isEqualTo("REQUEST_CHANGED");
        environmentForMigration.getPropertySources().remove("migration-intake");
        var alias = batch(c, new RegisterMigration.Member("second", "SYS", "0001", null, ref, null));
        assertThat(submit("001", alias).reason()).isEqualTo("MIGRATION_CLOSED");
        assertThat(jdbc.sql("SELECT request_id FROM migration_request WHERE status='CLOSED'")
                        .query(String.class)
                        .list())
                .containsExactly("request-001");
        assertThat(submit("001", c).result()).isEqualTo("CLOSED");
    }

    @Test
    @DisplayName("F-ACC-29 기한 전에 연결된 건은 만료 후에도 회원 번호와 최초 연결 시각을 유지한다")
    void completedMigrationRecheck() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        submit("001", c);
        signup.execute(request());
        var linked = submit("001", c);
        assertThat(linked.firstLoginCompletedAt()).isNotNull();
        jdbc.sql("UPDATE migration_agency SET retention_until=now()").update();
        assertThat(submit("001", c)).isEqualTo(linked);
    }

    @ParameterizedTest
    @ValueSource(strings = {"identity", "birth-date"})
    @DisplayName("F-ACC-29 기존 프로필 대조 키가 활성 버전보다 낮아도 동일인을 연결한다")
    void matchMigrationProfileVersion(String purpose) throws Exception {
        var id = signup.execute(request()).userId();
        var key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        var prefix = "moduta.account.protection." + purpose;
        var properties = environmentForMigration.getPropertySources();
        properties.addFirst(new MapPropertySource(
                "migration-version",
                Map.of(
                        prefix + ".version",
                        "2",
                        prefix + ".keys.2",
                        Base64.getEncoder().encodeToString(key))));
        try {
            var c = roster("001", "테스트", BIRTH_DATE);
            assertThat(submit("001", c).userId()).isEqualTo(id);
        } finally {
            properties.remove("migration-version");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-01·29 가입 당시 원천 확인 장애는 복구 후 재검증하고 일치한 회원만 한 번 연결한다")
    void retryMigrationAfterKeyRecovery(boolean matches) throws Exception {
        var c = roster("001", matches ? "테스트" : "다른이름", BIRTH_DATE);
        submit("001", c);
        Files.delete(memberFile(c));
        var unavailable = new java.util.concurrent.atomic.AtomicBoolean(true);
        doAnswer(call -> {
                    if (unavailable.get()) throw ACC_TEMPORARY_UNAVAILABLE.failure();
                    return call.callRealMethod();
                })
                .when(data)
                .open(eq("migration_source"), anyString(), eq("phone_cipher"), any(byte[].class));
        var id = signup.execute(request()).userId();
        assertThat(id).isNotNull();
        assertThat(submit("001", c).reason()).isEqualTo("SOURCE_UNAVAILABLE");
        assertThat(signupHolds()).isEmpty();
        unavailable.set(false);
        var recovered = Instant.now().plusSeconds(90000).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        doReturn(recovered).when(clock).instant();
        var outcomes = ConcurrentCalls.twice(() -> submit("001", c));
        for (var result : outcomes) {
            assertThat(result.error()).isNull();
            if (matches) {
                assertThat(result.value().userId()).isEqualTo(id);
                assertThat(result.value().firstLoginCompletedAt())
                        .isEqualTo(jdbc.sql("SELECT joined_at FROM account WHERE account_id=?")
                                .param(id)
                                .query(java.sql.Timestamp.class)
                                .single()
                                .toInstant());
            } else {
                assertThat(result.value().reason()).isEqualTo("NAME_MISMATCH");
                assertThat(result.value().firstRequestId()).isEqualTo("request-001");
            }
        }
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(matches ? 1 : 0);
        if (matches) {
            assertThat(jdbc.sql("""
                    SELECT o.occurred_at=a.joined_at AND (o.payload->>'completedAt')::timestamptz=a.joined_at
                    FROM outbox_event o JOIN account a ON a.account_id=o.payload->>'userId'
                    WHERE event_type='EV-ACC-12'
                    """).query(Boolean.class).single()).isTrue();
            assertThat(jdbc.sql("""
                    SELECT occurred_at=? AND (payload->>'occurredAt')::timestamptz=occurred_at
                        AND (payload->>'validUntil')::timestamptz=occurred_at+interval '24 hours'
                    FROM outbox_event WHERE event_type='EV-ACC-11' AND message_key='request-001'
                    """)
                            .param(java.sql.Timestamp.from(recovered))
                            .query(Boolean.class)
                            .single())
                    .isTrue();
            assertThat(signupHolds()).isEmpty();
        } else assertThat(signupHolds()).containsExactly("001:request-001:NAME_MISMATCH");
    }

    @Test
    @DisplayName("F-ACC-29 E6 원천이 복구돼도 가입 뒤 바뀐 번호 점유나 다른 요청으로는 연결하지 않는다")
    void rejectMigrationRetryAfterPhoneChange() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        submit("001", c);
        doThrow(ACC_TEMPORARY_UNAVAILABLE.failure())
                .doCallRealMethod()
                .when(data)
                .open(eq("migration_source"), anyString(), eq("phone_cipher"), any(byte[].class));
        var id = signup.execute(request()).userId();
        var alias = batch(
                c,
                new RegisterMigration.Member(
                        "another", "SYS", "0001", null, c.members().getFirst().memberDataRef(), null));
        assertThat(submit("001", alias).reason()).isEqualTo("SOURCE_UNAVAILABLE");
        jdbc.sql("""
            UPDATE citizen_profile p SET verified_at=a.joined_at+interval '1 second'
            FROM account a WHERE p.account_id=a.account_id AND a.account_id=?
            """).param(id).update();
        assertThat(submit("001", c).reason()).isEqualTo("SOURCE_UNAVAILABLE");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    private RegisterMigration.Outcome submit(String tenant, RegisterMigration.Command c) {
        return submitBatch(tenant, c).getFirst();
    }

    private List<RegisterMigration.Outcome> submitBatch(String tenant, RegisterMigration.Command c) {
        return register.execute(registrationKey(tenant), c).outcomes();
    }

    private IdempotencyKey registrationKey(String tenant) {
        return IdempotencyKey.of(
                UUID.randomUUID().toString(),
                new RequestActor(RequestActor.Type.SERVICE, tenant + ".integration"),
                new TenantId(tenant),
                Map.of());
    }

    @Test
    @DisplayName("F-ACC-29·01 계정 없이 대기하다 가입이 완료되면 지역별 일치 건만 한 번 연결한다")
    void waitingBeforeSignup() throws Exception {
        var first = roster("001", "테 스 트", null);
        assertThat(submit("001", first).result()).isEqualTo("WAITING");
        var second = roster("002", null, BIRTH_DATE);
        assertThat(submit("002", second).userId()).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM account WHERE role_code='CITIZEN'")
                        .query(Integer.class)
                        .single())
                .isZero();
        var command = request();
        var id = signup.execute(command).userId();
        assertThat(signup.execute(command).userId()).isEqualTo(id);
        assertThat(submit("001", first).userId()).isEqualTo(id);
        assertThat(submit("002", second).firstLoginCompletedAt()).isNotNull();
        assertThat(jdbc.sql("""
            SELECT tenant_id FROM outbox_event WHERE event_type='EV-ACC-12'
            AND topic='central.account.first-login-completed-region-'||tenant_id
            AND payload->>'userId'=? AND payload->'accountRequestIds'=jsonb_build_array('request-'||tenant_id)
            """).param(id).query(String.class).list()).containsExactlyInAnyOrder("001", "002");
    }

    @Test
    @DisplayName("F-ACC-29 신규 지역 등록 시 기존 회원을 대조하고 중복 요청은 알림을 반복하지 않는다")
    void existingBeforeRoster() throws Exception {
        var id = signup.execute(request()).userId();
        var c = roster("001", "테스트", BIRTH_DATE);
        assertThat(submit("001", c).userId()).isEqualTo(id);
        assertThat(submit("001", c).result()).isEqualTo("LINKED");
        assertThat(jdbc.sql("""
            SELECT count(*) FROM migration_source WHERE account_id=? AND phone_cipher IS NOT NULL
            AND name_cipher IS NOT NULL AND birth_date_cipher IS NOT NULL
            """).param(id).query(Integer.class).single()).isOne();
        assertThat(jdbc.sql("SELECT event_type FROM outbox_event WHERE event_type IN ('EV-ACC-11','EV-ACC-12')")
                        .query(String.class)
                        .list())
                .containsExactly("EV-ACC-11");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-29 전화번호만 있으면 가입 순서와 관계없이 고객센터 PASS 확인 전까지 연결하지 않는다")
    void phoneOnly(boolean existing) throws Exception {
        if (existing) signup.execute(request());
        var c = roster("001", " ", null);
        assertThat(submit("001", c).reason()).isEqualTo("PASS_REQUIRED");
        if (!existing) signup.execute(request());
        assertThat(submit("001", c).reason()).isEqualTo("PASS_REQUIRED");
        assertThat(signupHolds()).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM migration_source WHERE account_id IS NOT NULL")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-11','EV-ACC-12')")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    private List<String> signupHolds() {
        return jdbc.sql("""
                SELECT tenant_id || ':' || (payload->>'accountRequestId') || ':' || (payload->>'holdReason')
                FROM outbox_event WHERE event_type='EV-ACC-14'
                ORDER BY tenant_id
                """).query(String.class).list();
    }

    @Test
    @DisplayName("F-ACC-01·29 가입 대기 두 지역 중 불일치한 지역에만 회원 번호 없이 보류를 한 번 알린다")
    void signupMismatchNotification() throws Exception {
        var first = roster("001", "테스트", BIRTH_DATE);
        var second = roster("002", "테스트", "2001-02-28");
        assertThat(submit("001", first).result()).isEqualTo("WAITING");
        assertThat(submit("002", second).result()).isEqualTo("WAITING");
        Files.delete(memberFile(second));
        var command = request();
        var id = signup.execute(command).userId();
        assertThat(signup.execute(command).userId()).isEqualTo(id);
        assertThat(submit("002", second).firstRequestId()).isEqualTo("request-002");
        assertThat(submit("002", second).userId()).isNull();
        assertThat(signupHolds()).containsExactly("002:request-002:BIRTH_DATE_MISMATCH");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM outbox_event o JOIN migration_request r
                  ON r.tenant_id=o.tenant_id AND r.request_id=o.payload->>'accountRequestId'
                WHERE o.event_type='EV-ACC-14' AND o.schema_version=1
                  AND o.topic='central.account.first-login-completed-region-002'
                  AND o.message_key='002:request-002'
                  AND o.payload - 'accountRequestId' - 'holdReason' - 'heldAt' = '{}'::jsonb
                  AND (o.payload->>'heldAt')::timestamptz=r.held_at AND o.occurred_at=r.held_at
                  AND r.status='HELD' AND r.account_id IS NULL
                """).query(Integer.class).single()).isOne();
        assertThat(jdbc.sql("SELECT tenant_id FROM outbox_event WHERE event_type IN ('EV-ACC-12','EV-ACC-13')")
                        .query(String.class)
                        .list())
                .containsExactly("001");
    }

    @Test
    @DisplayName("F-ACC-01·29 모든 지역이 불일치하면 만료되지 않은 대기 건에만 보류 사유를 알린다")
    void signupHoldsExcludeExpired() throws Exception {
        submit("001", roster("001", "다른이름", "2001-02-28"));
        submit("002", roster("002", "테스트", "2001-02-28"));
        jdbc.sql("UPDATE migration_agency SET retention_until=now() WHERE tenant_id='002'")
                .update();
        signup.execute(request());
        assertThat(signupHolds()).containsExactly("001:request-001:NAME_MISMATCH");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-12','EV-ACC-13')")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-01·29 가입 대기 불일치 통지를 저장하지 못하면 보류와 가입 확정을 함께 되돌린다")
    void rollbackSignupHold() throws Exception {
        var c = roster("001", "다른이름", BIRTH_DATE);
        submit("001", c);
        var command = request();
        doThrow(new IllegalStateException("hold unavailable"))
                .doCallRealMethod()
                .when(outbox)
                .add(argThat(e -> "EV-ACC-14".equals(e.type().code())));
        assertThatThrownBy(() -> signup.execute(command))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("hold unavailable");
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        assertThat(signupHolds()).isEmpty();
        assertThat(signup.execute(command).userId()).isNotNull();
        assertThat(signupHolds()).containsExactly("001:request-001:NAME_MISMATCH");
    }

    @Test
    @DisplayName("F-ACC-01·29 생년월일 불일치는 해당 지역만 보류하고 이름 불일치는 우선 판정한다")
    void partialMatch() throws Exception {
        var first = roster("001", "테스트", "2001-02-28");
        submit("001", first);
        var second = roster("002", "다른이름", "2001-02-28");
        signup.execute(request());
        assertThat(submit("001", first).reason()).isEqualTo("BIRTH_DATE_MISMATCH");
        assertThat(submit("002", second).reason()).isEqualTo("NAME_MISMATCH");
    }

    @Test
    @DisplayName("F-ACC-01·29 보관 기한이 지난 지역은 제외하고 다른 지역의 일치 건만 연결한다")
    void expiredWaitingSource() throws Exception {
        submit("001", roster("001", "테스트", null));
        submit("002", roster("002", "테스트", null));
        jdbc.sql("UPDATE migration_agency SET retention_until=now() WHERE tenant_id='001'")
                .update();
        signup.execute(request());
        assertThat(jdbc.sql("SELECT tenant_id FROM migration_request WHERE account_id IS NOT NULL")
                        .query(String.class)
                        .list())
                .containsExactly("002");
    }

    private RegisterMigration.Command passBatch(String tenant, List<String> numbers) throws Exception {
        var c = migrationBatch(tenant, numbers, null);
        assertThat(submitBatch(tenant, c))
                .extracting(RegisterMigration.Outcome::reason)
                .containsExactly("PASS_REQUIRED", "PASS_REQUIRED");
        return c;
    }

    private RegisterMigration.Command migrationBatch(
            String tenant, List<String> numbers, @org.jspecify.annotations.Nullable String name) throws Exception {
        roster(tenant, null, null);
        var c = checkedBatch(tenant, numbers, name, "v2", "batch");
        seedKnownRetention(tenant);
        return c;
    }

    private RegisterMigration.Command checkedBatch(
            String tenant,
            List<String> numbers,
            @org.jspecify.annotations.Nullable String name,
            String version,
            String migration)
            throws Exception {
        String folder = tenant + "/account/members/ORG/" + version + "/B1/";
        Path dir = bucket.resolve(folder);
        Files.createDirectories(dir.resolve("records"));
        var entries = new ArrayList<MigrationFiles.Entry>();
        var members = new ArrayList<RegisterMigration.Member>();
        for (int i = 0; i < numbers.size(); i++) {
            String legacy = "member-" + i;
            String path = "records/" + UUID.randomUUID() + ".json";
            String ref = "s3://test/" + folder + path;
            String body = migrationJson.writeValueAsString(
                    new MigrationFiles.Member("SYS", legacy, null, numbers.get(i), name, null));
            Files.writeString(dir.resolve(path), body);
            entries.add(new MigrationFiles.Entry("SYS", legacy, null, ref, AccountInputs.digest(body)));
            members.add(new RegisterMigration.Member(tenant + "-" + i, "SYS", legacy, null, ref, null));
        }
        Files.writeString(
                dir.resolve("manifest.json"),
                migrationJson.writeValueAsString(new MigrationFiles.Manifest("ORG", version, List.of("SYS"), entries)));
        var c = new RegisterMigration.Command("ORG", "legacy", "close", Instant.now(), version, migration, members);
        precheck.execute(tenant, precheckRequest(c));
        return c;
    }

    @Test
    @DisplayName("F-ACC-29 E2 참조 오류 근거와 등록을 구분하고 원문 파기 후 참조를 맞바꿔도 정정된 등록을 유지한다")
    void swappedReferencesAfterDisposal() throws Exception {
        var original = migrationBatch("001", List.of(PHONE, "01000000002"), "테스트");
        var a = original.members().getFirst();
        var b = original.members().getLast();
        assertMismatchedReferences(original);
        assertThat(jdbc.sql("SELECT count(*) FROM migration_request")
                        .query(Integer.class)
                        .single())
                .isZero();
        for (var member : original.members()) {
            var other = member.equals(a) ? b : a;
            assertThat(jdbc.sql("""
                    SELECT count(*) FROM migration_receipt
                    WHERE tenant_id='001' AND migration_id=? AND request_id=?
                      AND first_result='HELD' AND first_reason='DATA_REF_MISMATCH'
                      AND member_ref_hash=? AND rejected_ref_hash=?
                    """)
                            .params(
                                    original.migrationRef(), member.accountRequestId(),
                                    AccountInputs.digest(member.memberDataRef()),
                                            AccountInputs.digest(other.memberDataRef()))
                            .query(Integer.class)
                            .single())
                    .isOne();
        }
        var corrected = batch(
                original,
                new RegisterMigration.Member(
                        "R3",
                        a.sourceSystemId(),
                        a.legacyMemberId(),
                        a.issueSeq(),
                        a.memberDataRef(),
                        a.accountRequestId()),
                new RegisterMigration.Member(
                        "R4",
                        b.sourceSystemId(),
                        b.legacyMemberId(),
                        b.issueSeq(),
                        b.memberDataRef(),
                        b.accountRequestId()));
        var waiting = submitBatch("001", corrected);
        assertThat(waiting).extracting(RegisterMigration.Outcome::result).containsExactly("WAITING", "WAITING");
        for (var member : original.members()) Files.delete(memberFile(batch(original, member)));
        assertMismatchedReferences(corrected);
        assertThat(submitBatch("001", corrected)).isEqualTo(waiting);
    }

    private void assertMismatchedReferences(RegisterMigration.Command command) {
        var a = command.members().getFirst();
        var b = command.members().getLast();
        var swapped = batch(
                command,
                new RegisterMigration.Member(
                        a.accountRequestId(),
                        a.sourceSystemId(),
                        a.legacyMemberId(),
                        a.issueSeq(),
                        b.memberDataRef(),
                        a.previousRequestId()),
                new RegisterMigration.Member(
                        b.accountRequestId(),
                        b.sourceSystemId(),
                        b.legacyMemberId(),
                        b.issueSeq(),
                        a.memberDataRef(),
                        b.previousRequestId()));
        assertThat(submitBatch("001", swapped)).hasSize(2).allSatisfy(result -> {
            assertThat(result.result()).isEqualTo("HELD");
            assertThat(result.reason()).isEqualTo("DATA_REF_MISMATCH");
            assertThat(result.userId()).isNull();
            assertThat(result.firstAcceptedAt()).isNull();
        });
    }

    @Test
    @DisplayName("F-ACC-29 두 지역에서 원천 순서가 반대여도 키 교체와 원본 파기 뒤 같은 회원 순서로 재연결한다")
    void concurrentRegionalRechecks() throws Exception {
        var numbers = List.of(PHONE, "01000000002");
        for (var tenant : List.of("001", "002")) {
            for (int i = 0; i < 2; i++) {
                jdbc.sql("""
                        INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key)
                        VALUES(?,?,'SYS',?)
                        """)
                        .params(
                                tenant + "-" + i,
                                tenant,
                                data.digest("migration", 1, "SOURCE", tenant, "SYS", "member-" + i))
                        .update();
            }
        }
        var first = migrationBatch("001", numbers, "테스트");
        var second = migrationBatch("002", numbers.reversed(), "테스트");
        assertThat(submitBatch("001", first))
                .extracting(RegisterMigration.Outcome::result)
                .containsExactly("WAITING", "WAITING");
        assertThat(submitBatch("002", second))
                .extracting(RegisterMigration.Outcome::result)
                .containsExactly("WAITING", "WAITING");
        for (var c : List.of(first, second)) {
            for (var m : c.members())
                Files.delete(bucket.resolve(m.memberDataRef().substring("s3://test/".length())));
        }
        new TransactionTemplate(transactions).executeWithoutResult(tx -> rotatePhoneKey());
        var unavailable = new java.util.concurrent.atomic.AtomicBoolean(true);
        doAnswer(call -> {
                    if (unavailable.get()) throw ACC_TEMPORARY_UNAVAILABLE.failure();
                    return call.callRealMethod();
                })
                .when(data)
                .open(eq("migration_source"), anyString(), eq("phone_cipher"), any(byte[].class));
        var users = List.of(
                signup.execute(request()).userId(),
                signup.execute(signupCommand(
                                numbers.getLast(),
                                start.execute(numbers.getLast()).verificationId(),
                                "Demo002"))
                        .userId());
        unavailable.set(false);
        var order = ThreadLocal.withInitial(() -> new ArrayList<String>());
        doAnswer(call -> {
                    com.moduta.common.event.outbox.OutboxEvent<?> event = call.getArgument(0);
                    order.get().add(event.messageKey().substring(4));
                    return call.callRealMethod();
                })
                .when(outbox)
                .add(argThat(event -> event.topic().startsWith("first-login-completed-region-")));
        var results = ConcurrentCalls.together(
                () -> {
                    assertThat(submitBatch("001", first))
                            .extracting(RegisterMigration.Outcome::userId)
                            .containsExactlyElementsOf(users);
                    return order.get();
                },
                () -> {
                    assertThat(submitBatch("002", second))
                            .extracting(RegisterMigration.Outcome::userId)
                            .containsExactlyElementsOf(users.reversed());
                    return order.get();
                });
        for (var result : results) assertThat(result.error()).isNull();
        assertThat(results.getFirst().value())
                .containsExactlyInAnyOrderElementsOf(users)
                .isEqualTo(results.getLast().value());
    }

    @Test
    @DisplayName("F-ACC-29 A2 두 지역의 영수증 순서가 반대여도 같은 회원 순으로 PASS를 처리한다")
    void concurrentMigrationPassBatches() throws Exception {
        String second = "01000000002";
        var numbers = List.of(PHONE, second);
        var users = List.of(
                signup.execute(request()).userId(),
                signup.execute(signupCommand(second, start.execute(second).verificationId(), "Demo002"))
                        .userId());
        var one = passBatch("001", numbers);
        var two = passBatch("002", numbers);
        var signing = new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048).generate();
        var root = bucket.resolve("support");
        for (var tenant : List.of("001", "002")) {
            var dir = Files.createDirectories(root.resolve(tenant));
            for (int i = 0; i < 2; i++) {
                String request = tenant + "-" + i;
                String receipt = tenant + "-" + (tenant.equals("001") ? i : 1 - i);
                var claims = new com.nimbusds.jwt.JWTClaimsSet.Builder()
                        .issuer("moduta-support")
                        .audience("account-migration")
                        .subject(users.get(i))
                        .jwtID(receipt)
                        .issueTime(Date.from(Instant.now()))
                        .expirationTime(Date.from(Instant.now().plusSeconds(180)))
                        .claim("tenantId", tenant)
                        .claim("accountRequestId", request)
                        .claim("passVerified", true)
                        .claim("ownershipVerified", true)
                        .build();
                var proof = new com.nimbusds.jwt.SignedJWT(
                        new com.nimbusds.jose.JWSHeader(com.nimbusds.jose.JWSAlgorithm.RS256), claims);
                proof.sign(new com.nimbusds.jose.crypto.RSASSASigner(signing));
                Files.writeString(dir.resolve(AccountInputs.digest(request) + ".jwt"), proof.serialize());
            }
        }
        var properties = environmentForMigration.getPropertySources();
        properties.addFirst(new MapPropertySource(
                "migration-support-test",
                Map.of(
                        "moduta.account.migration.support-inbox", root.toString(),
                        "moduta.account.migration.support-public-jwk",
                                signing.toPublicJWK().toJSONString())));
        try {
            var order = ThreadLocal.withInitial(() -> new ArrayList<String>());
            doAnswer(call -> {
                        String value = (String) call.callRealMethod();
                        order.get().add(users.get(numbers.indexOf(value)));
                        return value;
                    })
                    .when(data)
                    .open(eq("migration_source"), anyString(), eq("phone_cipher"), any(byte[].class));
            var results = ConcurrentCalls.together(
                    () -> {
                        confirmMigrationPass.execute("001");
                        assertThat(submitBatch("001", one))
                                .extracting(RegisterMigration.Outcome::userId)
                                .containsExactlyElementsOf(users);
                        return order.get();
                    },
                    () -> {
                        confirmMigrationPass.execute("002");
                        assertThat(submitBatch("002", two))
                                .extracting(RegisterMigration.Outcome::userId)
                                .containsExactlyElementsOf(users);
                        return order.get();
                    });
            for (var result : results) {
                assertThat(result.error()).isNull();
                assertThat(result.value())
                        .containsExactlyElementsOf(users.stream().sorted().toList());
            }
        } finally {
            properties.remove("migration-support-test");
        }
    }

    @Test
    @DisplayName("F-ACC-29 A2 고객센터 서명·회원·요청이 모두 일치하는 PASS 확인만 한 번 반영한다")
    void supportProof() throws Exception {
        var c = roster("001", null, null);
        var id = signup.execute(request()).userId();
        assertThat(submit("001", c).reason()).isEqualTo("PASS_REQUIRED");
        environmentForMigration.getPropertySources().remove("migration-intake");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> rotatePhoneKey());
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()").update();
        Files.delete(memberFile(c));
        var signing = new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048).generate();
        var inbox = Files.createDirectories(bucket.resolve("support/001"));
        environmentForMigration
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "migration-support-test",
                        Map.of(
                                "moduta.account.migration.support-inbox",
                                        inbox.getParent().toString(),
                                "moduta.account.migration.support-public-jwk",
                                        signing.toPublicJWK().toJSONString())));
        try {
            var path = inbox.resolve(AccountInputs.digest("request-001") + ".jwt");
            for (String subject : List.of("unrelated", Objects.requireNonNull(id))) {
                var claims = new com.nimbusds.jwt.JWTClaimsSet.Builder()
                        .issuer("moduta-support")
                        .audience("account-migration")
                        .subject(subject)
                        .jwtID("receipt-1")
                        .issueTime(Date.from(Instant.now()))
                        .expirationTime(Date.from(Instant.now().plusSeconds(180)))
                        .claim("tenantId", "001")
                        .claim("accountRequestId", "request-001")
                        .claim("passVerified", true)
                        .claim("ownershipVerified", true)
                        .build();
                var proof = new com.nimbusds.jwt.SignedJWT(
                        new com.nimbusds.jose.JWSHeader(com.nimbusds.jose.JWSAlgorithm.RS256), claims);
                proof.sign(new com.nimbusds.jose.crypto.RSASSASigner(signing));
                Files.writeString(path, proof.serialize());
                if (subject.equals(id)) {
                    var outside = new RegisterMigration.Member(
                            "other",
                            "SYS",
                            "missing",
                            null,
                            c.members().getFirst().memberDataRef(),
                            null);
                    var invalid = batch(c, c.members().getFirst(), outside);
                    assertThatThrownBy(() -> submit("001", invalid)).isInstanceOf(BusinessException.class);
                    assertThat(jdbc.sql("SELECT count(*) FROM migration_request WHERE pass_receipt_id IS NOT NULL")
                                    .query(Integer.class)
                                    .single())
                            .isZero();
                    assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                                    .query(Integer.class)
                                    .single())
                            .isZero();
                }
                assertThat(submit("001", c).reason()).isEqualTo("PASS_REQUIRED");
                if (subject.equals(id)) {
                    // 유효한 서명도 다른 파일명으로 전달되면 처리하지 않는다.
                    var wrongPath = path.resolveSibling(AccountInputs.digest("different-request") + ".jwt");
                    Files.move(path, wrongPath);
                    passScheduler.run();
                    assertThat(submit("001", c).reason()).isEqualTo("PASS_REQUIRED");
                    Files.move(wrongPath, path);
                    // EV-ACC-12 기록 뒤 보안 알림 저장 실패 시 증빙 소비와 회원 연결까지 롤백한다.
                    doThrow(new IllegalStateException("outbox unavailable"))
                            .doCallRealMethod()
                            .when(outbox)
                            .add(argThat(event -> "account-security-changed".equals(event.topic())));
                    passScheduler.run();
                    assertThat(jdbc.sql(
                                            "SELECT count(*) FROM migration_request WHERE status='HELD' AND hold_reason='PASS_REQUIRED' AND pass_receipt_id IS NULL AND account_id IS NULL")
                                    .query(Integer.class)
                                    .single())
                            .isOne();
                    assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                                    .query(Integer.class)
                                    .single())
                            .isZero();
                    var calls = ConcurrentCalls.together(
                            () -> {
                                passScheduler.run();
                                return true;
                            },
                            () -> {
                                passScheduler.run();
                                return true;
                            });
                    for (var call : calls) assertThat(call.error()).isNull();
                    // Integration 재조회 전 이미 해당 지역에 연결 통지가 한 번 기록돼야 한다.
                    assertThat(jdbc.sql("""
                            SELECT payload->>'userId' FROM outbox_event
                            WHERE event_type='EV-ACC-12' AND tenant_id='001'
                              AND topic='central.account.first-login-completed-region-001'
                              AND payload->'accountRequestIds'=jsonb_build_array('request-001'::text)
                              AND payload->'passReceiptId' IS NULL AND payload->'proof' IS NULL
                            """).query(String.class).list()).containsExactly(id);
                    assertThat(jdbc.sql(
                                            "SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-11' AND payload->>'targetUserId'=?")
                                    .param(id)
                                    .query(Integer.class)
                                    .single())
                            .isOne();
                } else {
                    passScheduler.run();
                }
                var result = submit("001", c);
                if (subject.equals(id)) assertThat(result.userId()).isEqualTo(id);
                else assertThat(result.reason()).isEqualTo("PASS_REQUIRED");
            }
            assertThat(submit("001", c).result()).isEqualTo("LINKED");
            assertThat(jdbc.sql("SELECT pass_receipt_id FROM migration_request")
                            .query(String.class)
                            .single())
                    .isEqualTo("receipt-1");
            assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                            .query(Integer.class)
                            .single())
                    .isOne();
        } finally {
            environmentForMigration.getPropertySources().remove("migration-support-test");
        }
    }

    @AfterEach
    void clearMigrationConfig() {
        environmentForMigration.getPropertySources().remove("migration-test");
        environmentForMigration.getPropertySources().remove("migration-intake");
    }

    @Test
    @DisplayName("F-ACC-29 API-ACC-62·93 다른 번호로 대기 건을 재확인한 뒤 중복 번호로 종료하고 두 번호 모두 최초 결과를 받는다")
    void closeViaAlias(@Autowired CloseMigration close) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var ref = c.members().getFirst().memberDataRef();
        var alias = batch(c, new RegisterMigration.Member("alias", "SYS", "0001", null, ref, null));
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        assertThat(submit("001", alias).firstRequestId()).isEqualTo("request-001");
        var command = new CloseMigration.Command(
                "ORG", "batch", List.of(closure("alias", "REFUSED"), closure("request-001", "REFUSED")));
        var rows = close.execute("001", command).members();
        assertThat(rows).extracting(CloseMigration.Reply::closeType).containsOnly("REQUEST_CLOSED");
        assertThat(rows.getFirst().closedAt())
                .isNotNull()
                .isEqualTo(rows.getLast().closedAt());
        assertThat(close.execute("001", command).members()).isEqualTo(rows);
        assertThat(submit("001", alias).reason()).isEqualTo("ORG_EXCLUDED");
        assertThat(submit("001", c).reason()).isEqualTo("ORG_EXCLUDED");
        var wrong = batch(c, new RegisterMigration.Member("alias", "SYS", "0001", null, "changed", null));
        assertThat(submit("001", wrong).reason()).isEqualTo("DATA_REF_MISMATCH");
        var wrongOriginal = batch(c, new RegisterMigration.Member("request-001", "SYS", "0001", null, "changed", null));
        assertThat(submit("001", wrongOriginal).reason()).isEqualTo("DATA_REF_MISMATCH");
        assertThat(submit("001", c).reason()).isEqualTo("ORG_EXCLUDED");
        var other = roster("002", "테스트", BIRTH_DATE);
        assertThat(submit("002", other).result()).isEqualTo("WAITING");
        var conflict = batch(c, new RegisterMigration.Member("request-002", "SYS", "0001", null, ref, null));
        assertThat(submit("001", conflict).reason()).isEqualTo("REQUEST_CHANGED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SOURCE_UNAVAILABLE", "CHECK_MISMATCH"})
    @DisplayName("F-ACC-29 A1 회원 자료 참조가 맞으면 원본 유실·대조 불일치 보류도 추가 등록 없이 닫는다")
    void closeTemporaryHold(String reason, @Autowired CloseMigration close) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var path = memberFile(c);
        if ("SOURCE_UNAVAILABLE".equals(reason)) Files.delete(path);
        else Files.writeString(path, Files.readString(path) + " ");
        assertThat(submit("001", c).reason()).isEqualTo(reason);
        var reply = close.execute(
                        "001", new CloseMigration.Command("ORG", "batch", List.of(closure("request-001", "REVOKED"))))
                .members()
                .getFirst();
        assertThat(reply.closeType()).isEqualTo("REQUEST_CLOSED");
        assertThat(submit("001", c).reason()).isEqualTo("ORG_EXCLUDED");
    }

    @Test
    @DisplayName("F-ACC-29 A1·E6 대기 중 만료된 중복 요청은 종료 사유를 기관 제외로 바꾸지 않는다")
    void alreadyExpired(@Autowired CloseMigration close) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var alias = batch(
                c,
                new RegisterMigration.Member(
                        "alias", "SYS", "0001", null, c.members().getFirst().memberDataRef(), null));
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        assertThat(submit("001", alias).result()).isEqualTo("WAITING");
        jdbc.sql("UPDATE migration_agency SET retention_until=now()").update();
        assertThat(submit("001", c).reason()).isEqualTo("MIGRATION_CLOSED");
        var reply = close.execute(
                        "001", new CloseMigration.Command("ORG", "batch", List.of(closure("alias", "REFUSED"))))
                .members()
                .getFirst();
        assertThat(reply.reason()).isEqualTo("NOT_FOUND");
        assertThat(submit("001", c).reason()).isEqualTo("MIGRATION_CLOSED");
    }

    @Test
    @DisplayName("F-ACC-09·29 D-ACC-95 탈퇴 참조의 DB 설명에 미연결 보류와 가입 대기를 포함한다")
    void withdrawalWaitingColumnComment() {
        assertThat(jdbc.sql("""
                SELECT col_description(attrelid,attnum) FROM pg_attribute
                WHERE attrelid='migration_request'::regclass AND attname='withdrawal_id'
                """).query(String.class).single())
                .isEqualTo("재반영 방지용 탈퇴 참조. 연결 건과 탈퇴 확정 시 본인 일치한 미연결 보류·가입 대기 건에 기록");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ownerKey", "otherKey", "name"})
    @DisplayName("F-ACC-09 R-ACC-07 이전 번호 키·원천 이름을 읽지 못해도 원복 통지와 로그인을 보장한다")
    void withdrawalWaitingRestoreFailure(String failure, @Autowired ExpireMigrations sweep) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE, false);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        boolean other = "otherKey".equals(failure);
        String number = other ? "01000000002" : PHONE;
        verifyFinal("f1");
        if (other) {
            assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
            new TransactionTemplate(transactions).executeWithoutResult(tx -> rotatePhoneKey());
        }
        String id = Objects.requireNonNull(
                signup.execute(signupCommand(number, start.execute(number).verificationId(), "Demo001"))
                        .userId());
        pendingWithdrawal(id, true);
        if (!other) assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
        if ("name".equals(failure)) {
            doThrow(ACC_TEMPORARY_UNAVAILABLE.failure())
                    .when(data)
                    .open(eq("migration_source"), anyString(), eq("name_cipher"), any());
        } else {
            if (!other) new TransactionTemplate(transactions).executeWithoutResult(tx -> rotatePhoneKey());
            doThrow(ACC_TEMPORARY_UNAVAILABLE.failure()).when(data).digest("phone", 1L, number);
        }
        clearInvocations(data);
        withdrawalChecks.execute();
        if ("name".equals(failure)) {
            verify(data, atLeastOnce()).open(eq("migration_source"), anyString(), eq("name_cipher"), any());
        } else {
            verify(data, atLeastOnce()).digest("phone", 1L, number);
        }
        assertThat(migrationCount("SELECT count(*) FROM account WHERE status='ACTIVE'"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM withdrawal_request WHERE status='RESTORED'"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-03'"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM migration_request WHERE status='WAITING'"))
                .isOne();
        assertThat(login.execute(new LoginCitizen.Command("demo001", password, false))
                        .result())
                .isEqualTo("LOGGED_IN");
        sweep.execute();
        assertThat(migrationCount("SELECT count(*) FROM migration_request WHERE status='WAITING'"))
                .isOne();
        assertThat(migrationCount(
                        "SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-04','EV-ACC-12','EV-ACC-14')"))
                .isZero();

        if ("name".equals(failure)) {
            doCallRealMethod().when(data).open(eq("migration_source"), anyString(), eq("name_cipher"), any());
        } else {
            doCallRealMethod().when(data).digest("phone", 1L, number);
        }
        assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("UNCHANGED");
        var results = ConcurrentCalls.twice(() -> {
            sweep.execute();
            return true;
        });
        assertThat(results).allSatisfy(r -> assertThat(r.error()).isNull());
        sweep.execute();
        withdrawalChecks.execute();
        var outcome = submit("001", c);
        assertThat(outcome.result()).isEqualTo(other ? "WAITING" : "LINKED");
        assertThat(outcome.userId()).isEqualTo(other ? null : id);
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-03'"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'"))
                .isEqualTo(other ? 0 : 1);
        assertThat(migrationCount("""
            SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-11' AND payload->'params'->>'action'='MIGRATION_LINKED'
            """)).isEqualTo(other ? 0 : 1);
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-04','EV-ACC-14')"))
                .isZero();
    }

    @MockitoSpyBean
    RecheckRestoredMigrations restoredMigrations;

    @Test
    @DisplayName("F-ACC-24·29 원복 대조 후보는 기간 수신 건과 프로필 판을 기준으로 여러 지역과 100명 경계에서 한 번씩 찾는다")
    void restoredMigrationCandidates(@Autowired ExpireMigrations sweep) throws Exception {
        for (String tenant : List.of("001", "002")) {
            assertThat(submit(tenant, roster(tenant, "테스트", BIRTH_DATE, false)).result())
                    .isEqualTo("WAITING");
        }
        var owners = new ArrayList<String>();
        doAnswer(call -> {
                    owners.add(call.getArgument(0, String.class));
                    return null;
                })
                .when(restoredMigrations)
                .execute(anyString());
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.sql("""
                INSERT INTO account(account_id,role_code,status,login_id,password_hash)
                SELECT id,'CITIZEN',CASE WHEN id='rec206' THEN 'WITHDRAWING' ELSE 'ACTIVE' END,id,'$argon2id$v=19$fixture'
                FROM (SELECT 'rec'||lpad(i::text,3,'0') id FROM generate_series(1,207) i) members
                """).update();
            jdbc.sql("""
                INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,verified_at)
                SELECT account_id,'CITIZEN',CASE WHEN account_id='rec001' THEN ? ELSE lpad(right(account_id,3),64,'0') END,
                    1,decode('01'||repeat('00',37),'hex'),now() FROM account WHERE account_id LIKE 'rec%'
                """).param(data.digest("phone", 1L, PHONE)).update();
            jdbc.sql("""
                INSERT INTO withdrawal_request(withdrawal_id,account_id,receipt_hash,receipt_expires_at,accepted_at,
                    is_forfeit_agreed,consent_scope,status,rental_lock,billing_lock,reject_reason,first_deadline,first_retry_at)
                SELECT account_id,account_id,account_id,now()+interval '1 day',now(),true,'v1','RESTORED',
                    'REJECTED','WAITING','FEE_PENDING',now(),now()+interval '2 minutes'
                FROM citizen_profile WHERE account_id LIKE 'rec%' AND account_id<>'rec207'
                """).update();
            sweep.execute();
            assertThat(owners).isEmpty();
            seedKnownRetention("001");
            seedKnownRetention("002");
            sweep.execute();
            assertThat(owners).containsExactly("rec001");

            // 교체 도중 기준 판을 먼저 또는 나중에 바꿔도 대조 대상은 각 프로필에 저장한 판을 따른다.
            jdbc.sql("SET CONSTRAINTS fk_citizen_profile_phone_key_epoch DEFERRED")
                    .update();
            jdbc.sql("UPDATE citizen_profile SET phone_key_version=2 WHERE account_id BETWEEN 'rec003' AND 'rec207'")
                    .update();
            var expected = jdbc.sql("""
                SELECT account_id FROM account WHERE account_id BETWEEN 'rec001' AND 'rec205' AND account_id<>'rec002'
                ORDER BY account_id
                """).query(String.class).list();
            owners.clear();
            sweep.execute();
            assertThat(owners).containsExactlyElementsOf(expected);
            jdbc.sql("UPDATE phone_key_epoch SET key_version=2").update();
            owners.clear();
            sweep.execute();
            assertThat(owners).containsExactlyElementsOf(expected);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"active", "expired", "withdrawing", "expiryFailure"})
    @DisplayName("F-ACC-24·29 원복 확정 직후 중단돼도 남은 대기 건은 재기동 후 기한을 다시 확인한다")
    void withdrawalWaitingRestoreInterrupted(
            String state, @Autowired ExpireMigrations sweep, @Autowired CloseMigration close) throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var c = roster("001", "테스트", BIRTH_DATE, false);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        verifyFinal("f1");
        pendingWithdrawal(id, true);
        assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
        // 원복이 커밋된 뒤 즉시 대조 호출을 잃은 상태를 만든다. 복구에 메모리나 요청 재전송을 쓰지 않는다.
        doNothing().when(restoredMigrations).execute(id);
        withdrawalChecks.execute();
        verify(restoredMigrations).execute(id);
        assertThat(migrationCount("SELECT count(*) FROM withdrawal_request WHERE status='RESTORED'"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM migration_request WHERE status='WAITING'"))
                .isOne();
        doCallRealMethod().when(restoredMigrations).execute(id);
        if ("expired".equals(state))
            jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '2 years'")
                    .update();
        if ("withdrawing".equals(state)) pendingWithdrawal(id, true);
        if ("expiryFailure".equals(state)) {
            assertThat(submit("002", roster("002", null, null)).reason()).isEqualTo("PASS_REQUIRED");
            jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '4 years' WHERE tenant_id='002'")
                    .update();
            var failedTx = mock(TransactionTemplate.class);
            doThrow(new IllegalStateException("expiry failed")).when(failedTx).executeWithoutResult(any());
            var failedSweep = new ExpireMigrations(jdbc, close, restoredMigrations, failedTx);
            assertThatThrownBy(failedSweep::execute)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("expiry failed");
            assertThat(migrationCount(
                            "SELECT count(*) FROM migration_request WHERE tenant_id='001' AND final_result='LINKED'"))
                    .isOne();
        }
        sweep.execute();
        sweep.execute();
        boolean linked = "active".equals(state) || "expiryFailure".equals(state);
        verify(restoredMigrations, times(linked ? 2 : 1)).execute(id);
        var outcome = submit("001", c);
        switch (state) {
            case "expired" -> assertThat(outcome.reason()).isEqualTo("MIGRATION_CLOSED");
            case "withdrawing" -> assertThat(outcome.result()).isEqualTo("WAITING");
            default -> assertThat(outcome.userId()).isEqualTo(id);
        }
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-03'"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'"))
                .isEqualTo(linked ? 1 : 0);
    }

    @Test
    @DisplayName("F-ACC-09·29 원복 뒤 한 지역의 연결 통지가 실패해도 다른 지역은 즉시 연결하고 남은 건만 재대조한다")
    void withdrawalWaitingRestorePartialFailure(@Autowired ExpireMigrations sweep) throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        for (String tenant : List.of("001", "002")) {
            var c = roster(tenant, "테스트", BIRTH_DATE, false);
            assertThat(submit(tenant, c).result()).isEqualTo("WAITING");
            rosterVersion(tenant, "테스트", BIRTH_DATE, "version-f1", "request-" + tenant, null, "f1", false);
        }
        pendingWithdrawal(id, true);
        for (String tenant : List.of("001", "002")) {
            var command = new ApplyMigrationRetention.Command(
                    "ORG",
                    "batch",
                    "version-f1",
                    "f1",
                    "batch",
                    List.of(new ApplyMigrationRetention.Member("request-" + tenant, "SYS", "0001", null, 1)));
            assertThat(retention.execute(tenant, command).members().getFirst().result())
                    .isEqualTo("APPLIED");
        }
        doThrow(new IllegalStateException("outbox unavailable"))
                .doCallRealMethod()
                .when(outbox)
                .add(argThat(event -> "first-login-completed-region-001".equals(event.topic())));
        withdrawalChecks.execute();
        assertThat(migrationCount("SELECT count(*) FROM migration_request WHERE status='WAITING' AND tenant_id='001'"))
                .isOne();
        assertThat(migrationCount(
                        "SELECT count(*) FROM migration_request WHERE final_result='LINKED' AND tenant_id='002'"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'"))
                .isOne();
        sweep.execute();
        sweep.execute();
        assertThat(migrationCount("SELECT count(*) FROM migration_request WHERE final_result='LINKED'"))
                .isEqualTo(2);
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'"))
                .isEqualTo(2);
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-03'"))
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-29 A1·E4 등록 때부터 탈퇴 처리 중인 회원은 탈퇴 원복을 확인한 뒤 요청만 닫는다")
    void closeWithdrawalHold(@Autowired CloseMigration close) throws Exception {
        var id = signup.execute(request()).userId();
        var c = roster("001", "테스트", BIRTH_DATE);
        jdbc.sql("UPDATE account SET status='WITHDRAWING' WHERE account_id=?")
                .param(id)
                .update();
        assertThat(submit("001", c).reason()).isEqualTo("WITHDRAWING");
        var command = new CloseMigration.Command("ORG", "batch", List.of(closure("request-001", "REFUSED")));
        assertThat(close.execute("001", command).members().getFirst().reason()).isEqualTo("WITHDRAWING");
        jdbc.sql("UPDATE account SET status='ACTIVE' WHERE account_id=?")
                .param(id)
                .update();
        assertThat(close.execute("001", command).members().getFirst().closeType())
                .isEqualTo("REQUEST_CLOSED");
    }

    @Autowired
    IssueWithdrawalReceipt withdrawalReceipts;

    @Autowired
    ApplyWithdrawal withdrawals;

    @Autowired
    RecheckWithdrawals withdrawalChecks;

    private ApplyWithdrawal.Result withdraw(String id) {
        var user = loginForWithdrawal(id);
        return withdrawals.execute(
                user,
                new ApplyWithdrawal.Command(
                        withdrawalReceipts.execute(user).receipt(),
                        new ApplyWithdrawal.Verification("PASSWORD", password, null),
                        true,
                        true));
    }

    private void approveWithdrawal() {
        doReturn(ApiResponse.of(new RentalWithdrawalClient.Reply("LOCKED", null, false, Instant.now())))
                .when(rentalWithdrawal)
                .lock(anyString(), any());
        when(billingWithdrawal.lock(anyString(), any()))
                .thenReturn(ApiResponse.of(new BillingWithdrawalClient.Reply("LOCKED", "PROCESSING", 0, List.of())));
    }

    private void pendingWithdrawal(String id, boolean restore) {
        when(rentalWithdrawal.lock(anyString(), any()))
                .thenThrow(RemoteCallException.noResponse("rental", new java.io.IOException()));
        var pending = withdraw(id);
        assertThat(pending.status()).isEqualTo("PENDING");
        jdbc.sql("UPDATE withdrawal_request SET next_check_at=now() WHERE withdrawal_id=?")
                .param(pending.withdrawalRequestId())
                .update();
        if (restore) {
            doReturn(ApiResponse.of(new RentalWithdrawalClient.Reply("REJECTED", "FEE_PENDING", false, null)))
                    .when(rentalWithdrawal)
                    .lock(anyString(), any());
        } else approveWithdrawal();
    }

    private int migrationCount(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }

    @ParameterizedTest
    @ValueSource(strings = {"both", "name", "birth"})
    @DisplayName("F-ACC-09·29 D-ACC-95 기간 미수신 대기는 있는 항목이 모두 일치하면 종료하고 재가입·정정으로 다시 연결하지 않는다")
    void withdrawalWaiting(String fields) throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var c = roster("001", fields.equals("birth") ? null : "테스트", fields.equals("name") ? null : BIRTH_DATE, false);
        var key = registrationKey("001");
        var first = register.execute(key, c).outcomes().getFirst();
        assertThat(first.result()).isEqualTo("WAITING");
        assertThat(first.userId()).isNull();
        var alias = batch(
                c,
                new RegisterMigration.Member(
                        "alias", "SYS", "0001", null, c.members().getFirst().memberDataRef(), null));
        assertThat(submit("001", alias).result()).isEqualTo("WAITING");
        var other = switch (fields) {
            case "birth" -> roster("002", null, null, false);
            case "name" -> roster("002", "다른이름", BIRTH_DATE, false);
            default -> roster("002", "테스트", "1991-09-21", false);
        };
        assertThat(submit("002", other).reason())
                .isEqualTo(
                        switch (fields) {
                            case "birth" -> "PASS_REQUIRED";
                            case "name" -> "NAME_MISMATCH";
                            default -> "BIRTH_DATE_MISMATCH";
                        });
        verifyFinal("f1");
        Files.delete(memberFile(c));
        approveWithdrawal();
        assertThat(withdraw(id).status()).isEqualTo("CONFIRMED");
        assertThat(migrationCount("""
            SELECT count(*) FROM migration_source WHERE tenant_id='001' AND is_closed AND account_id IS NULL
            AND legacy_member_cipher IS NULL AND phone_cipher IS NULL AND name_cipher IS NULL AND birth_date_cipher IS NULL
            """)).isOne();
        assertThat(migrationCount("SELECT count(*) FROM migration_match WHERE tenant_id='001'"))
                .isZero();
        assertThat(migrationCount("SELECT count(*) FROM migration_source WHERE tenant_id='002' AND NOT is_closed"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-04'"))
                .isEqualTo(2);
        assertThat(migrationCount("""
            SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-04' AND tenant_id IS NULL
            AND NOT jsonb_exists(payload,'accountRequestIds')
            """)).isOne();
        assertThat(migrationCount("""
            SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-04' AND tenant_id='001'
            AND payload->'accountRequestIds'=jsonb_build_array('alias','request-001')
            """)).isOne();
        assertThat(register.execute(key, c).outcomes().getFirst()).isEqualTo(first);
        assertThat(periodResult("f1", "batch", 1).reason()).isEqualTo("ALREADY_CLOSED");
        doReturn(Instant.now().plusSeconds(61)).when(clock).instant();
        assertThat(signup.execute(request()).userId()).isNotNull().isNotEqualTo(id);
        var correction = batch(
                c,
                new RegisterMigration.Member(
                        "corrected", "SYS", "0001", null, c.members().getFirst().memberDataRef(), "request-001"));
        for (var request : List.of(c, alias, correction)) {
            var closed = submit("001", request);
            assertThat(closed.result()).isEqualTo("CLOSED");
            assertThat(closed.reason()).isEqualTo("WITHDRAWN");
            assertThat(closed.userId()).isNull();
            assertThat(closed.firstLoginCompletedAt()).isNull();
            assertThat(closed.firstAcceptedAt()).isEqualTo(first.firstAcceptedAt());
        }
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'"))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "before",
                "during",
                "restoreDuring",
                "restoreAfter",
                "restoreExpired",
                "raceConfirm",
                "raceRestore"
            })
    @DisplayName("F-ACC-09·26·29 기간 수신과 탈퇴 확정·원복의 순서, 만료와 경합에도 지역 통지와 연결은 한 번만 남는다")
    void withdrawalWaitingOrder(String order, @Autowired CloseMigration close) throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var c = roster("001", "테스트", BIRTH_DATE, false);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        verifyFinal("f1");
        boolean before = order.equals("before");
        boolean restore = order.startsWith("restore") || order.equals("raceRestore");
        boolean expired = order.equals("restoreExpired");
        if (before) assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
        pendingWithdrawal(id, restore);
        var refusal = new CloseMigration.Command("ORG", "batch", List.of(closure("request-001", "REFUSED")));
        var reply = close.execute("001", refusal).members().getFirst();
        assertThat(reply.result()).isEqualTo("HELD");
        assertThat(reply.reason()).isEqualTo("WITHDRAWING");
        if (expired)
            jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '2 years'")
                    .update();
        if (order.startsWith("race")) {
            var results = ConcurrentCalls.together(
                    () -> {
                        withdrawalChecks.execute();
                        return "checked";
                    },
                    () -> {
                        var period = periodResult("f1", "batch", 1);
                        return Objects.toString(period.reason(), period.result());
                    });
            assertThat(results).allSatisfy(r -> assertThat(r.error()).isNull());
            assertThat(results.getLast().value()).isIn("APPLIED", "ALREADY_CLOSED");
        } else {
            if (!before && !order.equals("restoreAfter")) {
                assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
                assertThat(submit("001", c).result()).isEqualTo("WAITING");
            }
            withdrawalChecks.execute();
            if (order.equals("restoreAfter")) {
                assertThat(submit("001", c).result()).isEqualTo("WAITING");
                assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
            }
        }
        withdrawalChecks.execute();
        assertThat(jdbc.sql("SELECT status FROM account WHERE account_id=?")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo(restore ? "ACTIVE" : "WITHDRAWN");
        var result = submit("001", c);
        if (restore && !expired) {
            assertThat(result.result()).isEqualTo("LINKED");
            assertThat(result.userId()).isEqualTo(id);
        } else {
            assertThat(result.reason()).isEqualTo(expired ? "MIGRATION_CLOSED" : "WITHDRAWN");
        }
        var replay = periodResult("f1", "batch", 1);
        if ("ALREADY_CLOSED".equals(replay.reason())) assertThat(order).isEqualTo("raceConfirm");
        else assertThat(replay.result()).isEqualTo("UNCHANGED");
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-03'"))
                .isEqualTo(restore ? 1 : 0);
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-04'"))
                .isEqualTo(restore ? 0 : 2);
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'"))
                .isEqualTo(before || (restore && !expired) ? 1 : 0);
        assertThat(migrationCount("""
            SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-11' AND payload->'params'->>'action'='MIGRATION_LINKED'
            """)).isEqualTo(before || (restore && !expired) ? 1 : 0);
    }

    @Test
    @DisplayName("F-ACC-09·29 D-ACC-95 정정 전 중복 보류만 본인과 일치하면 현재 대기 원천을 파기하지 않는다")
    void withdrawalWaitingCorrectedProof() throws Exception {
        var command = request();
        String old = Objects.requireNonNull(signup.execute(new SignupCitizen.Command(
                        command.signupProof(), PHONE, "demo001", password, "이전회원", BIRTH_DATE, command.consent()))
                .userId());
        var first = roster("001", "테스트", BIRTH_DATE, false);
        assertThat(submit("001", first).reason()).isEqualTo("NAME_MISMATCH");
        var duplicate = batch(
                first,
                new RegisterMigration.Member(
                        "alias", "SYS", "0001", null, first.members().getFirst().memberDataRef(), null));
        assertThat(submit("001", duplicate).reason()).isEqualTo("NAME_MISMATCH");
        assertThat(migrationCount("SELECT count(*) FROM migration_receipt WHERE request_id='alias'"))
                .isOne();
        approveWithdrawal();
        assertThat(withdraw(old).status()).isEqualTo("CONFIRMED");
        var corrected = rosterVersion("001", "이전회원", BIRTH_DATE, "v2", "corrected", "request-001", "batch", false);
        assertThat(submit("001", corrected).result()).isEqualTo("WAITING");
        doReturn(Instant.now().plusSeconds(61)).when(clock).instant();
        String current = Objects.requireNonNull(signup.execute(request()).userId());
        // 문자 재요청 간격만 넘긴다. 새 로그인 세션은 탈퇴 판정과 같은 실제 시각에 발급한다.
        doCallRealMethod().when(clock).instant();
        assertThat(withdraw(current).status()).isEqualTo("CONFIRMED");
        assertThat(submit("001", corrected).result()).isEqualTo("WAITING");
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-04' AND tenant_id='001'"))
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-09 A2 기간 미수신 대기 건의 이전 키를 읽을 수 없어도 탈퇴 거절은 원복한다")
    void withdrawalWaitingRestoreWithoutPeriod() throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var c = roster("001", "테스트", BIRTH_DATE, false);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        pendingWithdrawal(id, true);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> rotatePhoneKey());
        doThrow(ACC_TEMPORARY_UNAVAILABLE.failure()).when(data).digest("phone", 1L, PHONE);
        withdrawalChecks.execute();
        assertThat(migrationCount("SELECT count(*) FROM account WHERE status='ACTIVE'"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM migration_request WHERE status='WAITING'"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-03'"))
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-29 E4·E8 처리 중 기간 수신 뒤 원복하면 가입 전 대기의 불일치를 한 번만 알린다")
    void withdrawalWaitingRestoreMismatch() throws Exception {
        var c = roster("001", "다른이름", BIRTH_DATE, false);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        verifyFinal("f1");
        pendingWithdrawal(id, true);
        assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        withdrawalChecks.execute();
        assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("UNCHANGED");
        assertThat(submit("001", c).reason()).isEqualTo("NAME_MISMATCH");
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-14'"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-04','EV-ACC-12')"))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-09·29 D-ACC-95 가입 전 대기 건의 불일치·프로필 정보 부족은 탈퇴로 닫거나 지역에 알리지 않는다")
    void withdrawalWaitingUnverified(boolean incomplete) throws Exception {
        var c = roster("001", incomplete ? "테스트" : "다른이름", BIRTH_DATE, false);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        if (incomplete)
            jdbc.sql(
                            "UPDATE citizen_profile SET birth_date_cipher=NULL,birth_date_key=NULL,birth_date_key_version=NULL")
                    .update();
        approveWithdrawal();
        assertThat(withdraw(id).status()).isEqualTo("CONFIRMED");
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        assertThat(migrationCount(
                        "SELECT count(*) FROM migration_source WHERE NOT is_closed AND phone_cipher IS NOT NULL"))
                .isOne();
        assertThat(migrationCount(
                        "SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-04' AND tenant_id IS NOT NULL"))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"key", "cipher", "outbox"})
    @DisplayName("F-ACC-09 R-ACC-16 대기 건의 이전 키·암호문 확인 또는 지역 통지 저장 실패는 확정과 파기를 함께 취소한다")
    void withdrawalWaitingRollback(String failure) throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var c = roster("001", "테스트", BIRTH_DATE, false);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        approveWithdrawal();
        var user = loginForWithdrawal(id);
        var receipt = withdrawalReceipts.execute(user).receipt();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> rotatePhoneKey());
        switch (failure) {
            case "key" ->
                doThrow(ACC_TEMPORARY_UNAVAILABLE.failure()).when(data).digest("phone", 1L, PHONE);
            case "cipher" ->
                doThrow(ACC_TEMPORARY_UNAVAILABLE.failure())
                        .when(data)
                        .open(eq("citizen_profile"), eq(id), eq("name_cipher"), any());
            default ->
                doThrow(new IllegalStateException("outbox unavailable"))
                        .when(outbox)
                        .add(argThat(event -> "withdrawal-confirmed-region-001".equals(event.topic())));
        }
        var result = withdrawals.execute(
                user,
                new ApplyWithdrawal.Command(
                        receipt, new ApplyWithdrawal.Verification("PASSWORD", password, null), true, true));
        assertThat(result.status()).isEqualTo("PENDING");
        verify(billingWithdrawal).lock(anyString(), any());
        assertThat(
                        migrationCount(
                                "SELECT count(*) FROM account JOIN citizen_profile USING(account_id) WHERE status='WITHDRAWING'"))
                .isOne();
        assertThat(migrationCount(
                        "SELECT count(*) FROM migration_request WHERE status='WAITING' AND withdrawal_id IS NULL"))
                .isOne();
        assertThat(migrationCount(
                        "SELECT count(*) FROM migration_source WHERE NOT is_closed AND phone_cipher IS NOT NULL"))
                .isOne();
        assertThat(migrationCount("SELECT count(*) FROM migration_match")).isOne();
        assertThat(migrationCount("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-04'"))
                .isZero();
    }

    private CurrentUser loginForWithdrawal(String id) {
        login.execute(new LoginCitizen.Command("demo001", password, false));
        return jdbc.sql("SELECT session_id,session_version FROM login_session WHERE account_id=?")
                .param(id)
                .query((r, n) ->
                        new CurrentUser(id, UserRole.CITIZEN, null, r.getString(1), r.getLong(2), "NORMAL", null, null))
                .single();
    }

    @Test
    @DisplayName("F-ACC-09 R-ACC-16 이전 검색 키를 읽지 못하면 탈퇴 확정과 개인정보 파기를 함께 보류한다")
    void withdrawalAfterTemporaryHoldMissingKey(
            @Autowired IssueWithdrawalReceipt issue, @Autowired ApplyWithdrawal apply) throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        temporaryHold();
        var user = loginForWithdrawal(id);
        var receipt = issue.execute(user).receipt();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> rotatePhoneKey());
        doThrow(ACC_TEMPORARY_UNAVAILABLE.failure()).when(data).digest("phone", 1L, PHONE);
        when(rentalWithdrawal.lock(anyString(), any()))
                .thenReturn(ApiResponse.of(new RentalWithdrawalClient.Reply("LOCKED", null, false, Instant.now())));
        when(billingWithdrawal.lock(anyString(), any()))
                .thenReturn(ApiResponse.of(new BillingWithdrawalClient.Reply("LOCKED", "PROCESSING", 0, List.of())));
        var result = apply.execute(
                user,
                new ApplyWithdrawal.Command(
                        receipt, new ApplyWithdrawal.Verification("PASSWORD", password, null), true, true));
        assertThat(result.status()).isEqualTo("PENDING");
        verify(billingWithdrawal).lock(anyString(), any());
        assertThat(jdbc.sql("SELECT status FROM account JOIN citizen_profile USING(account_id) WHERE account_id=?")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo("WITHDRAWING");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-04'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    private RegisterMigration.Command temporaryHold() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var path = memberFile(c);
        var body = Files.readString(path);
        Files.delete(path);
        assertThat(submit("001", c).reason()).isEqualTo("SOURCE_UNAVAILABLE");
        Files.writeString(path, body);
        return c;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-29 E4 API-ACC-93 최초 보류 사유가 원본 유실이어도 탈퇴 중 재판정한 회원의 철회는 보류한다")
    void withdrawalAfterTemporaryHoldDefersClosure(boolean rotate, @Autowired CloseMigration close) throws Exception {
        var id = signup.execute(request()).userId();
        var c = temporaryHold();
        jdbc.sql("UPDATE account SET status='WITHDRAWING' WHERE account_id=?")
                .param(id)
                .update();
        assertThat(submit("001", c).reason()).isEqualTo("WITHDRAWING");
        if (rotate) new TransactionTemplate(transactions).executeWithoutResult(tx -> rotatePhoneKey());
        var command = new CloseMigration.Command("ORG", "batch", List.of(closure("request-001", "REFUSED")));
        var result = close.execute("001", command).members().getFirst();
        assertThat(result.result()).isEqualTo("HELD");
        assertThat(result.reason()).isEqualTo("WITHDRAWING");
        jdbc.sql("UPDATE account SET status='ACTIVE' WHERE account_id=?")
                .param(id)
                .update();
        assertThat(close.execute("001", command).members().getFirst().closeType())
                .isEqualTo("REQUEST_CLOSED");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"true,false", "false,false", "true,true", "false,true"})
    @DisplayName("F-ACC-09·26·29 R-ACC-13 원본 유실 보류는 재요청 여부와 무관하게 탈퇴 확정 시 종료하고 재가입해도 다시 연결하지 않는다")
    void withdrawalAfterTemporaryHoldClosesSource(
            boolean resubmit,
            boolean rotate,
            @Autowired IssueWithdrawalReceipt issue,
            @Autowired ApplyWithdrawal apply,
            @Autowired RecheckWithdrawals recheck)
            throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var c = temporaryHold();
        var other = roster("002", "다른이름", BIRTH_DATE);
        assertThat(submit("002", other).reason()).isEqualTo("NAME_MISMATCH");
        var user = loginForWithdrawal(id);
        var receipt = issue.execute(user).receipt();
        when(rentalWithdrawal.lock(anyString(), any()))
                .thenThrow(RemoteCallException.noResponse("rental", new java.io.IOException()));
        var pending = apply.execute(
                user,
                new ApplyWithdrawal.Command(
                        receipt, new ApplyWithdrawal.Verification("PASSWORD", password, null), true, true));
        assertThat(pending.status()).isEqualTo("PENDING");
        if (resubmit) assertThat(submit("001", c).reason()).isEqualTo("WITHDRAWING");
        if (rotate) new TransactionTemplate(transactions).executeWithoutResult(tx -> rotatePhoneKey());
        assertThat(jdbc.sql("SELECT first_reason FROM migration_receipt WHERE request_id='request-001'")
                        .query(String.class)
                        .single())
                .isEqualTo("SOURCE_UNAVAILABLE");
        doReturn(ApiResponse.of(new RentalWithdrawalClient.Reply("LOCKED", null, false, Instant.now())))
                .when(rentalWithdrawal)
                .lock(anyString(), any());
        when(billingWithdrawal.lock(anyString(), any()))
                .thenReturn(ApiResponse.of(new BillingWithdrawalClient.Reply("LOCKED", "PROCESSING", 0, List.of())));
        jdbc.sql("UPDATE withdrawal_request SET next_check_at=now() WHERE withdrawal_id=?")
                .param(pending.withdrawalRequestId())
                .update();
        recheck.execute();
        assertThat(jdbc.sql("SELECT status FROM account WHERE account_id=?")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo("WITHDRAWN");
        assertThat(jdbc.sql("SELECT is_closed FROM migration_source WHERE tenant_id='001'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("""
             SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-04' AND tenant_id='001'
               AND payload->'accountRequestIds'=jsonb_build_array('request-001') AND payload->>'withdrawalRequestId'=?
             """)
                        .param(pending.withdrawalRequestId())
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("SELECT is_closed FROM migration_source WHERE tenant_id='002'")
                        .query(Boolean.class)
                        .single())
                .isFalse();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-04' AND tenant_id='002'")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(submit("001", c).result()).isEqualTo("CLOSED");
        doReturn(Instant.now().plusSeconds(61)).when(clock).instant();
        assertThat(signup.execute(request()).userId()).isNotNull().isNotEqualTo(id);
        assertThat(submit("001", c).result()).isEqualTo("CLOSED");
        assertThat(jdbc.sql("SELECT count(*) FROM migration_request WHERE account_id IS NOT NULL")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-29 E4 가입 대기에서 원본 확인 장애로 바뀐 등록 건도 탈퇴 중에는 기관 철회를 보류한다")
    void withdrawalAfterTemporaryHoldInRegistration(@Autowired CloseMigration close) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        doThrow(ACC_TEMPORARY_UNAVAILABLE.failure())
                .doCallRealMethod()
                .when(data)
                .open(eq("migration_source"), anyString(), eq("phone_cipher"), any(byte[].class));
        var id = signup.execute(request()).userId();
        assertThat(jdbc.sql("SELECT hold_reason FROM migration_request WHERE status='HELD' AND first_result='WAITING'")
                        .query(String.class)
                        .single())
                .isEqualTo("SOURCE_UNAVAILABLE");
        jdbc.sql("UPDATE account SET status='WITHDRAWING' WHERE account_id=?")
                .param(id)
                .update();
        var command = new CloseMigration.Command("ORG", "batch", List.of(closure("request-001", "REFUSED")));
        assertThat(close.execute("001", command).members().getFirst().reason()).isEqualTo("WITHDRAWING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"NAME_MISMATCH", "PASS_REQUIRED"})
    @DisplayName("F-ACC-29 E4 전화번호만 같고 본인 대조가 불일치하거나 증빙이 없으면 다른 계정의 탈퇴가 철회를 막지 않는다")
    void withdrawalAfterTemporaryHoldIgnoresUnmatched(String reason, @Autowired CloseMigration close) throws Exception {
        var id = signup.execute(request()).userId();
        var c = "PASS_REQUIRED".equals(reason) ? roster("001", null, null) : roster("001", "다른이름", BIRTH_DATE);
        assertThat(submit("001", c).reason()).isEqualTo(reason);
        jdbc.sql("UPDATE account SET status='WITHDRAWING' WHERE account_id=?")
                .param(id)
                .update();
        var command = new CloseMigration.Command("ORG", "batch", List.of(closure("request-001", "REFUSED")));
        assertThat(close.execute("001", command).members().getFirst().closeType())
                .isEqualTo("REQUEST_CLOSED");
    }

    @Autowired
    ApplyMigrationRetention retention;

    private void verifyFinal(String id) throws Exception {
        rosterVersion("001", "테스트", BIRTH_DATE, "version-" + id, "request-001", null, id, false);
    }

    private ApplyMigrationRetention.Command period(String id, String previous, int years) {
        return new ApplyMigrationRetention.Command(
                "ORG",
                "batch",
                "version-" + id,
                id,
                previous,
                List.of(new ApplyMigrationRetention.Member("request-001", "SYS", "0001", null, years)));
    }

    private ApplyMigrationRetention.Reply periodResult(String id, String previous, int years) {
        return retention.execute("001", period(id, previous, years)).members().getFirst();
    }

    private CloseMigration.Reply expire(CloseMigration close) {
        return close.execute(
                        "001",
                        new CloseMigration.Command(
                                "ORG", "batch", List.of(closure("request-001", "RETENTION_EXPIRED"))))
                .members()
                .getFirst();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-29 P5 기간 수신 전 가입 순서와 관계없이 대기하고 수신 때 한 번 연결한다")
    void retentionAfterSignup(boolean active, @Autowired CloseMigration close) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE, false);
        if (active) signup.execute(request());
        var first = submit("001", c);
        assertThat(first.result()).isEqualTo("WAITING");
        assertThat(first.firstAcceptedAt()).isNotNull();
        if (!active) signup.execute(request());
        Files.delete(memberFile(c));
        var alias = batch(
                c,
                new RegisterMigration.Member(
                        "alias", "SYS", "0001", null, c.members().getFirst().memberDataRef(), null));
        assertThat(submit("001", alias).firstAcceptedAt()).isEqualTo(first.firstAcceptedAt());
        assertThat(submit("001", c)).isEqualTo(first);
        assertThat(expire(close).reason()).isEqualTo("SERVICE_NOT_STARTED");
        verifyFinal("f1");
        Instant beforeReceipt = jdbc.sql("SELECT clock_timestamp()")
                .query((r, n) -> r.getTimestamp(1).toInstant())
                .single();
        assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
        assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("UNCHANGED");
        assertThat(periodResult("f2", "f1", 3).reason()).isEqualTo("ALREADY_LINKED");
        var linked = submit("001", c);
        assertThat(linked.result()).isEqualTo("LINKED");
        assertThat(linked.firstAcceptedAt()).isEqualTo(first.firstAcceptedAt());
        assertThat(linked.firstLoginCompletedAt()).isAfterOrEqualTo(beforeReceipt);
        assertThat(jdbc.sql("""
            SELECT (payload->>'completedAt')::timestamptz FROM outbox_event WHERE event_type='EV-ACC-12'
            """).query((r, n) -> r.getTimestamp(1).toInstant()).single())
                .isEqualTo(linked.firstLoginCompletedAt());
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '2 years'")
                .update();
        assertThat(expire(close).reason()).isEqualTo("NOT_FIRST_LOGIN_PENDING");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-29 API-ACC-96 확정본 누락·충돌을 거절하고 3년에서 1년으로 정정하면 즉시 파기한다")
    void retentionCorrection(@Autowired CloseMigration close) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE, false);
        var waiting = submit("001", c);
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '2 years'")
                .update();
        assertThat(expire(close).reason()).isEqualTo("RETENTION_UNKNOWN");
        assertThat(periodResult("f1", "batch", 3).reason()).isEqualTo("VERSION_NOT_READY");
        verifyFinal("f1");
        verifyFinal("f2");
        var swapped = new ApplyMigrationRetention.Command(
                "ORG",
                "batch",
                "version-f1",
                "f2",
                "batch",
                period("f1", "batch", 3).members());
        assertThat(retention.execute("001", swapped).members().getFirst().reason())
                .isEqualTo("VERSION_NOT_READY");
        assertThat(periodResult("f2", "f1", 1).reason()).isEqualTo("PREVIOUS_MISMATCH");
        assertThat(periodResult("f1", "batch", 3).result()).isEqualTo("APPLIED");
        assertThat(periodResult("f1", "batch", 1).reason()).isEqualTo("VERSION_CONFLICT");
        assertThat(expire(close).reason()).isEqualTo("RETENTION_NOT_EXPIRED");
        assertThat(submit("001", c)).isEqualTo(waiting);
        assertThat(periodResult("f2", "f1", 1).result()).isEqualTo("APPLIED");
        assertThat(periodResult("f2", "f1", 1).result()).isEqualTo("UNCHANGED");
        assertThat(periodResult("f3", "f2", 3).reason()).isEqualTo("ALREADY_CLOSED");
        var result = expire(close);
        assertThat(result.closeType()).isEqualTo("REQUEST_CLOSED");
        assertThat(expire(close)).isEqualTo(result);
        assertThat(submit("001", c).reason()).isEqualTo("MIGRATION_CLOSED");
        assertThat(submit("001", c).firstAcceptedAt()).isEqualTo(waiting.firstAcceptedAt());
        assertThat(jdbc.sql("SELECT count(*) FROM migration_match")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("""
            SELECT is_closed AND legacy_member_cipher IS NULL AND phone_cipher IS NULL AND name_cipher IS NULL
              AND birth_date_cipher IS NULL AND check_id IS NULL AND input_hash IS NULL
            FROM migration_source JOIN migration_request USING(tenant_id,source_id)
            """).query(Boolean.class).single()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    @DisplayName("F-ACC-24·29 PASS 보류는 기간 수신만으로 풀리지 않고 자체 만료와 요청 종료의 결과가 같다")
    void retentionSweep(int years, @Autowired CloseMigration close, @Autowired ExpireMigrations sweep)
            throws Exception {
        var c = roster("001", null, null, false);
        var held = submit("001", c);
        assertThat(held.reason()).isEqualTo("PASS_REQUIRED");
        assertThat(held.firstAcceptedAt()).isNull();
        verifyFinal("f1");
        assertThat(periodResult("f1", "batch", years).result()).isEqualTo("APPLIED");
        assertThat(submit("001", c)).isEqualTo(held);
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '4 years'")
                .update();
        if (years == 1) assertThat(expire(close).result()).isEqualTo("CLOSED");
        else sweep.execute();
        var first = expire(close);
        assertThat(first.result()).isEqualTo("CLOSED");
        assertThat(first.closedAt()).isNotNull();
        sweep.execute();
        assertThat(expire(close)).isEqualTo(first);
        assertThat(submit("001", c).reason()).isEqualTo("MIGRATION_CLOSED");
    }

    @Test
    @DisplayName("F-ACC-29 개시 3년 경과만으로 기간 미수신 대기 건을 닫지 않는다")
    void retentionUnknown(@Autowired CloseMigration close, @Autowired ExpireMigrations sweep) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE, false);
        var first = submit("001", c);
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '4 years'")
                .update();
        sweep.execute();
        assertThat(submit("001", c)).isEqualTo(first);
        assertThat(expire(close).reason()).isEqualTo("RETENTION_UNKNOWN");
    }

    @Test
    @DisplayName("F-ACC-29 API-ACC-62 대기 중 1년 경계가 지나면 가입을 연결하지 않고 재확인에서 최초 종료를 남긴다")
    void retentionRecheck(@Autowired CloseMigration close) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE, false);
        var first = submit("001", c);
        verifyFinal("f1");
        assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '1 year'")
                .update();
        signup.execute(request());
        var closed = submit("001", c);
        assertThat(closed.reason()).isEqualTo("MIGRATION_CLOSED");
        assertThat(closed.firstAcceptedAt()).isEqualTo(first.firstAcceptedAt());
        assertThat(expire(close).closeType()).isEqualTo("REQUEST_CLOSED");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-29 E6 회원 대조값을 일부 파기한 판은 목록 유무와 무관하게 409로 답하고 다른 회원의 대기는 유지한다")
    void retentionPurgedReplay(@Autowired CloseMigration close, @Autowired MockMvc mvc) throws Exception {
        var c = migrationBatch("001", List.of(PHONE, "01000000002"), "테스트");
        var original = submitBatch("001", c);
        var command = precheckRequest(c);
        var check = precheck.execute("001", command);
        var caller = fromService(com.moduta.common.core.service.ServiceModule.INTEGRATION, new TenantId("001"));
        var member = new CloseMigration.Member("001-0", "SYS", "member-0", null, "REFUSED");
        assertThat(close.execute("001", new CloseMigration.Command("ORG", "batch", List.of(member)))
                        .members()
                        .getFirst()
                        .result())
                .isEqualTo("CLOSED");
        jdbc.sql("UPDATE migration_check SET migration_id=NULL WHERE tenant_id='001' AND check_id=?")
                .param(check.checkId())
                .update();
        var manifest = memberFile(c).getParent().resolveSibling("manifest.json");
        for (var remove : List.of(false, true)) {
            if (remove) Files.delete(manifest);
            mvc.perform(post("/internal/account/migrations/prechecks")
                            .with(caller)
                            .contentType("application/json")
                            .content(migrationJson.writeValueAsBytes(command)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_MIGRATION_REPLAY_PURGED"))
                    .andExpect(jsonPath("$.data.duplicates").doesNotExist());
        }
        assertThat(jdbc.sql("""
            SELECT status='DONE' AND is_replay_purged AND migration_id='batch' AND
                (SELECT count(*) FROM migration_match m WHERE m.tenant_id=c.tenant_id AND m.check_id=c.check_id)=1
            FROM migration_check c WHERE tenant_id='001' AND check_id=?
            """).param(check.checkId()).query(Boolean.class).single())
                .isTrue();
        assertThat(submit("001", batch(c, c.members().getLast()))).isEqualTo(original.getLast());
        assertThat(submit("001", batch(c, c.members().getFirst())).reason()).isEqualTo("ORG_EXCLUDED");
    }

    @Test
    @DisplayName("F-ACC-24 운영 종료 뒤 안내 명단 검증이 지연돼도 기한이 된 대기 건은 자체 파기한다")
    void retentionAfterTenantEnd(@Autowired CloseMigration close, @Autowired ExpireMigrations sweep) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE, false);
        submit("001", c);
        verifyFinal("f1");
        assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
        jdbc.sql("""
            UPDATE tenant_followup SET service_opened_at=now()-interval '2 years',
                ended_at=now()-interval '18 months' WHERE tenant_id='001'
            """).update();
        assertThatThrownBy(() -> expire(close))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_TENANT_ENDED));
        sweep.execute();
        sweep.execute();
        assertThat(jdbc.sql("""
            SELECT r.close_reason='RETENTION_EXPIRED' AND r.close_type='REQUEST_CLOSED'
              AND h.closed_at=r.closed_at AND s.is_closed AND s.phone_cipher IS NULL
              AND r.input_hash IS NULL AND r.check_id IS NULL
            FROM migration_request r JOIN migration_receipt h USING(tenant_id,source_id,request_id)
            JOIN migration_source s USING(tenant_id,source_id) WHERE r.tenant_id='001' AND r.request_id='request-001'
            """).query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT count(*) FROM migration_match WHERE tenant_id='001'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-29 P5 기한 뒤 처음 받은 기간은 기존 가입 시각으로 소급하지 않고 즉시 닫는다")
    void retentionLateFirstPeriod(@Autowired CloseMigration close) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE, false);
        var first = submit("001", c);
        signup.execute(request());
        verifyFinal("f1");
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '1 year' WHERE tenant_id='001'")
                .update();
        assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
        assertThat(expire(close).closeType()).isEqualTo("REQUEST_CLOSED");
        var ended = submit("001", c);
        assertThat(ended.reason()).isEqualTo("MIGRATION_CLOSED");
        assertThat(ended.firstAcceptedAt()).isEqualTo(first.firstAcceptedAt());
        assertThat(ended.firstLoginCompletedAt()).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-29 P5 종전 확정본은 이관 번호를 추정하지 않고 같은 사전 검사 재확인 뒤 반영한다")
    void retentionLegacyCheck() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE, false);
        submit("001", c);
        var finalVersion = rosterVersion("001", "테스트", BIRTH_DATE, "version-f1", "request-001", null, "f1", false);
        jdbc.sql("UPDATE migration_check SET migration_id=NULL WHERE tenant_id='001' AND snapshot_version='version-f1'")
                .update();
        assertThat(periodResult("f1", "batch", 1).reason()).isEqualTo("VERSION_NOT_READY");
        Files.delete(memberFile(finalVersion));
        assertThat(precheck.execute("001", precheckRequest(finalVersion)).status())
                .isEqualTo("DONE");
        assertThat(periodResult("f1", "batch", 1).result()).isEqualTo("APPLIED");
    }

    @Test
    @DisplayName("F-ACC-29 API-ACC-96 지역·호출자·중복·연수를 검증하고 성공한 회원의 판과 기간만 돌려준다")
    void retentionApi(@Autowired MockMvc mvc) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE, false);
        submit("001", c);
        verifyFinal("f1");
        var url = "/internal/account/migrations/member-retentions";
        var caller = fromService(com.moduta.common.core.service.ServiceModule.INTEGRATION, new TenantId("001"));
        var command = period("f1", "batch", 1);
        var body = migrationJson.writeValueAsBytes(command);
        mvc.perform(post(url)
                        .with(fromService(com.moduta.common.core.service.ServiceModule.TENANT))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post(url)
                        .with(fromService(
                                com.moduta.common.core.service.ServiceModule.INTEGRATION, new TenantId("002")))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isConflict());
        var m = command.members().getFirst();
        for (var invalid : List.of(
                period("f1", "batch", 2),
                period("f1", "f1", 1),
                new ApplyMigrationRetention.Command("ORG", "batch", "version-f1", "f1", "batch", List.of(m, m)))) {
            mvc.perform(post(url)
                            .with(caller)
                            .contentType("application/json")
                            .content(migrationJson.writeValueAsBytes(invalid)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        }
        mvc.perform(post(url).with(caller).contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members[0].result").value("APPLIED"))
                .andExpect(jsonPath("$.data.members[0].sourceVersion").value("version-f1"))
                .andExpect(jsonPath("$.data.members[0].finalId").value("f1"))
                .andExpect(jsonPath("$.data.members[0].previousId").value("batch"))
                .andExpect(jsonPath("$.data.members[0].retentionYears").value(1));
    }

    private static final String VERIFIED_AT = "2026-12-15T09:00:00+09:00";

    private EmptyRosterEvidence emptyRoster() {
        return new EmptyRosterEvidence("001", "ORG", "R", "v0", 0, VERIFIED_AT, "batch");
    }

    private ApplyMigrationRetention.Command added(EmptyRosterEvidence evidence) {
        return new ApplyMigrationRetention.Command(
                "ORG", "batch", "v1", "batch", "R", period("batch", "R", 1).members(), evidence);
    }

    private org.springframework.test.web.servlet.ResultActions postPeriod(
            MockMvc mvc, ApplyMigrationRetention.Command c) throws Exception {
        return mvc.perform(post("/internal/account/migrations/member-retentions")
                .with(fromService(com.moduta.common.core.service.ServiceModule.INTEGRATION, new TenantId("001")))
                .contentType("application/json")
                .content(migrationJson.writeValueAsBytes(c)));
    }

    @Test
    @DisplayName("F-ACC-29 API-ACC-96 빈 마감 명단은 최초 0명 근거가 모두 맞아야 추가 등록한 회원에게 반영한다")
    void retentionEmptyRoster(@Autowired MockMvc mvc) throws Exception {
        var registration = roster("001", "테스트", BIRTH_DATE, false);
        submit("001", registration);
        for (var e : Arrays.asList(
                null,
                new EmptyRosterEvidence("002", "ORG", "R", "v0", 0, VERIFIED_AT, "batch"),
                new EmptyRosterEvidence("001", "OTHER", "R", "v0", 0, VERIFIED_AT, "batch"),
                new EmptyRosterEvidence("001", "ORG", "X", "v0", 0, VERIFIED_AT, "batch"),
                new EmptyRosterEvidence("001", "ORG", "R", "v1", 0, VERIFIED_AT, "batch"),
                new EmptyRosterEvidence("001", "ORG", "R", "v0", 0, VERIFIED_AT, "other"),
                new EmptyRosterEvidence("001", "ORG", "R", "v0", 1, VERIFIED_AT, "batch"),
                new EmptyRosterEvidence("001", "ORG", "R", "v0", 0.1, VERIFIED_AT, "batch"),
                new EmptyRosterEvidence("001", "ORG", "R", "v0", "0", VERIFIED_AT, "batch"),
                new EmptyRosterEvidence("001", "ORG", "R", "v0", 0, null, "batch"),
                new EmptyRosterEvidence("001", "ORG", "R", "v0", 0, "invalid", "batch"))) {
            postPeriod(mvc, added(e))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.members[0].result").value("HELD"))
                    .andExpect(jsonPath("$.data.members[0].reason").value("VERSION_NOT_READY"))
                    .andExpect(jsonPath("$.data.members[0].finalId").doesNotExist());
        }
        var both = new ApplyMigrationRetention.Command(
                "ORG", "batch", "v1", "batch", "R", List.of(historyMember(List.of())), emptyRoster());
        postPeriod(mvc, both)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        assertNoPeriod();
        postPeriod(mvc, added(emptyRoster()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members[0].result").value("APPLIED"))
                .andExpect(jsonPath("$.data.members[0].previousId").value("R"))
                .andExpect(jsonPath("$.data.members[0].sourceVersion").value("v1"));
        postPeriod(mvc, added(null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members[0].result").value("UNCHANGED"));
        verifyFinal("next");
        assertThat(periodResult("next", "R", 3).reason()).isEqualTo("PREVIOUS_MISMATCH");
        assertThat(periodResult("next", "batch", 3).result()).isEqualTo("APPLIED");
    }

    private void assertNoPeriod() {
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM migration_source WHERE retention_years IS NOT NULL OR account_id IS NOT NULL OR is_closed")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-29 P5 실제 검사한 명단은 빈 명단으로 대체하지 않고 기존 추가 등록 경로를 유지한다")
    void retentionExistingRoster() throws Exception {
        var registration = roster("001", "테스트", BIRTH_DATE, false);
        submit("001", registration);
        verifyFinal("R");
        assertThat(retention
                        .execute("001", added(emptyRoster()))
                        .members()
                        .getFirst()
                        .reason())
                .isEqualTo("VERSION_NOT_READY");
        assertNoPeriod();
        assertThat(retention.execute("001", added(null)).members().getFirst().result())
                .isEqualTo("APPLIED");
    }

    private ApplyMigrationRetention.Member historyMember(List<Correction> history) {
        return new ApplyMigrationRetention.Member("request-001", "SYS", "0001", null, 1, history);
    }

    private ApplyMigrationRetention.Command correctedPeriod(List<Correction> history) {
        return new ApplyMigrationRetention.Command(
                "ORG", "batch", "version-D", "D", "C", List.of(historyMember(history)));
    }

    private static final Correction A = new Correction("batch", null, "v1", true, null);
    private static final Correction B = new Correction("B", "batch", "version-B", true, "ref-B");
    private static final Correction C = new Correction("C", "B", "version-C", true, "ref-C");

    @Test
    @DisplayName("F-ACC-29 API-ACC-96 마감 정정 이력의 판 단절과 증빙 부족을 구별하고 같은 요청으로 보완한다")
    void retentionCorrectionHistory(@Autowired MockMvc mvc) throws Exception {
        submit("001", roster("001", "테스트", BIRTH_DATE, false));
        verifyFinal("B");
        verifyFinal("C");
        var c = correctedPeriod(List.of(A, B, C));
        postPeriod(mvc, c)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members[0].reason").value("VERSION_NOT_READY"));
        verifyFinal("D");
        for (var history : List.of(
                List.of(A, C),
                List.of(B, C),
                List.of(A, C, B),
                List.of(A, B, B, C),
                List.of(A, new Correction("B", "X", null, true, "ref-B"), C),
                List.of(new Correction("batch", null, null, true, null), C),
                List.of(A, B),
                List.of(new Correction("batch", "C", "v1", true, "ref-A"), B, C),
                List.of(A, new Correction("B", "batch", "v1", true, "ref-B"), C),
                List.of(A, new Correction("D", "batch", "version-B", true, "ref-B"), C),
                List.of(new Correction("batch", null, "v1", true, "ref-A"), B, C))) {
            postPeriod(mvc, correctedPeriod(history))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.members[0].reason").value("PREVIOUS_MISMATCH"));
        }
        for (var step : List.of(
                new Correction("B", "batch", "unknown", true, "ref-B"),
                new Correction("B", "batch", "version-B", false, "ref-B"),
                new Correction("B", "batch", "version-B", "true", "ref-B"),
                new Correction("B", "batch", "version-B", true, false),
                new Correction("B", "batch", null, true, "ref-B"),
                new Correction("B", "batch", "version-B", true, " "),
                new Correction("B", "batch", "version-B", true, null))) {
            postPeriod(mvc, correctedPeriod(List.of(A, step, C)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.members[0].reason").value("VERSION_NOT_READY"));
        }
        assertNoPeriod();
        postPeriod(mvc, c)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members[0].result").value("APPLIED"))
                .andExpect(jsonPath("$.data.members[0].previousId").value("C"))
                .andExpect(jsonPath("$.data.members[0].finalId").value("D"));
        assertThat(periodResult("D", "C", 1).result()).isEqualTo("UNCHANGED");
        assertThat(periodResult("D", "C", 3).reason()).isEqualTo("VERSION_CONFLICT");
        verifyFinal("E");
        var skipped = new ApplyMigrationRetention.Command("ORG", "batch", "version-E", "E", "C", c.members());
        assertThat(retention.execute("001", skipped).members().getFirst().reason())
                .isEqualTo("PREVIOUS_MISMATCH");
        assertThat(periodResult("E", "D", 3).result()).isEqualTo("APPLIED");
    }

    @Test
    @DisplayName("F-ACC-29 P5 같은 판의 다른 회원 검사로 보완할 수 없고 묶음에서 해당 원천만 보류한다")
    void retentionMixedHistory(@Autowired MockMvc mvc) throws Exception {
        roster("001", null, null, false);
        var numbers = List.of(PHONE, "01000000002");
        var registrations = checkedBatch("001", numbers, "테스트", "version-A", "A");
        assertThat(submitBatch("001", registrations))
                .extracting(RegisterMigration.Outcome::result)
                .containsExactly("WAITING", "WAITING");
        checkedBatch("001", numbers.subList(0, 1), "테스트", "version-B", "B");
        checkedBatch("001", numbers, "테스트", "version-D", "D");
        var history = List.of(
                new Correction("A", "preliminary", "version-A", true, null),
                new Correction("B", "A", "version-B", true, "ref-B"));
        var c = new ApplyMigrationRetention.Command(
                "ORG",
                "A",
                "version-D",
                "D",
                "B",
                List.of(
                        new ApplyMigrationRetention.Member("001-0", "SYS", "member-0", null, 3, history),
                        new ApplyMigrationRetention.Member("001-1", "SYS", "member-1", null, 1, history),
                        new ApplyMigrationRetention.Member("unknown", "SYS", "missing", null, 1, history)));
        postPeriod(mvc, c)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members[0].result").value("APPLIED"))
                .andExpect(jsonPath("$.data.members[1].result").value("HELD"))
                .andExpect(jsonPath("$.data.members[1].reason").value("VERSION_NOT_READY"))
                .andExpect(jsonPath("$.data.members[2].reason").value("NOT_FOUND"));
        assertThat(jdbc.sql("""
                SELECT request_id FROM migration_request JOIN migration_source USING(tenant_id,source_id)
                WHERE retention_years IS NOT NULL
                """).query(String.class).list()).containsExactly("001-0");
        var wrong = new ApplyMigrationRetention.Member("001-1", "SYS", "member-1", "2", 1, history);
        postPeriod(mvc, new ApplyMigrationRetention.Command("ORG", "A", "version-D", "D", "B", List.of(wrong)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members[0].reason").value("REF_MISMATCH"));
    }

    @Test
    @DisplayName("F-ACC-29 P5 이관 번호가 같아도 등록 당시의 검사 판이 다르면 최초 근거로 쓰지 않는다")
    void retentionWrongRegistrationVersion() throws Exception {
        submit("001", roster("001", "테스트", BIRTH_DATE, false));
        rosterVersion("001", "테스트", BIRTH_DATE, "other", "request-001", null, "batch", false);
        verifyFinal("B");
        verifyFinal("C");
        verifyFinal("D");
        var other = new Correction("batch", null, "other", true, null);
        var wrong = correctedPeriod(List.of(other, B, C));
        assertThat(retention.execute("001", wrong).members().getFirst().reason())
                .isEqualTo("VERSION_NOT_READY");
        var wrongFinal = new ApplyMigrationRetention.Command(
                "ORG", "batch", "other", "batch", "R", added(null).members(), emptyRoster());
        assertThat(retention.execute("001", wrongFinal).members().getFirst().reason())
                .isEqualTo("VERSION_NOT_READY");
        assertNoPeriod();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-29 P5 최초 근거 반영과 연결·통지는 함께 롤백되며 동시 재전송은 한 번만 연결한다")
    void retentionEvidenceRollbackAndReplay(boolean empty) throws Exception {
        var registration = roster("001", "테스트", BIRTH_DATE, false);
        submit("001", registration);
        signup.execute(request());
        if (!empty) {
            verifyFinal("B");
            verifyFinal("C");
            verifyFinal("D");
        }
        var c = empty
                ? added(emptyRoster())
                : correctedPeriod(List.of(new Correction("batch", "prior", "v1", true, "ref-A"), B, C));
        doThrow(new IllegalStateException("completion unavailable"))
                .doCallRealMethod()
                .when(outbox)
                .add(argThat(e -> "EV-ACC-12".equals(e.type().code())));
        assertThatThrownBy(() -> retention.execute("001", c))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("completion unavailable");
        assertNoPeriod();
        assertThat(submit("001", registration).result()).isEqualTo("WAITING");
        var calls = ConcurrentCalls.twice(
                () -> retention.execute("001", c).members().getFirst().result());
        assertThat(calls).allSatisfy(call -> assertThat(call.error()).isNull());
        assertThat(calls).extracting(ConcurrentCalls.Outcome::value).containsExactlyInAnyOrder("APPLIED", "UNCHANGED");
        assertThat(submit("001", registration).result()).isEqualTo("LINKED");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                        .query(Integer.class)
                        .single())
                .isOne();
        var next = new ApplyMigrationRetention.Command(
                "ORG", "batch", "version-E", "E", c.finalId(), c.members(), c.emptyRosterEvidence());
        assertThat(retention.execute("001", next).members().getFirst().reason()).isEqualTo("ALREADY_LINKED");
    }

    @Test
    @DisplayName("F-ACC-29 P5 빈 명단 증빙으로도 만료된 원천은 연결하거나 다시 열 수 없다")
    void retentionEmptyRosterExpired() throws Exception {
        var registration = roster("001", "테스트", BIRTH_DATE, false);
        submit("001", registration);
        signup.execute(request());
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '1 year'")
                .update();
        var c = added(emptyRoster());
        assertThat(retention.execute("001", c).members().getFirst().result()).isEqualTo("APPLIED");
        assertThat(submit("001", registration).reason()).isEqualTo("MIGRATION_CLOSED");
        assertThat(retention.execute("001", c).members().getFirst().result()).isEqualTo("UNCHANGED");
        var changed = new ApplyMigrationRetention.Command(
                "ORG", "batch", "v1", "batch", "R", period("batch", "R", 3).members(), emptyRoster());
        assertThat(retention.execute("001", changed).members().getFirst().reason())
                .isEqualTo("ALREADY_CLOSED");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-29 API-ACC-96 최초 증빙이 있어도 100건 한도와 운영 종료를 먼저 확인한다")
    void retentionEvidenceBatchErrors(@Autowired MockMvc mvc) throws Exception {
        submit("001", roster("001", "테스트", BIRTH_DATE, false));
        var members = java.util.stream.IntStream.range(0, 101)
                .mapToObj(i -> new ApplyMigrationRetention.Member("id-" + i, "SYS", "member-" + i, null, 1))
                .toList();
        postPeriod(mvc, new ApplyMigrationRetention.Command("ORG", "batch", "v1", "batch", "R", members, emptyRoster()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_BATCH_LIMIT_EXCEEDED"));
        jdbc.sql("""
            UPDATE tenant_followup SET service_opened_at=now()-interval '2 years',
                ended_at=now()-interval '18 months' WHERE tenant_id='001'
            """).update();
        postPeriod(mvc, added(emptyRoster()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_ENDED"));
        assertNoPeriod();
    }

    private CloseMigration.Member closure(String id, String reason) {
        return new CloseMigration.Member(id, "SYS", "0001", null, reason);
    }

    @Test
    @DisplayName("F-ACC-29 API-ACC-93 관할·호출자·건수와 묶음 범위를 확인하고 요청 키 없이 회원별 결과를 재현한다")
    void migrationClosures(@Autowired MockMvc mvc) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        Files.delete(memberFile(c));
        String url = "/internal/account/migrations/member-closures";
        var caller = fromService(com.moduta.common.core.service.ServiceModule.INTEGRATION, new TenantId("001"));
        var m = closure("request-001", "LEGACY_LEFT");
        var rows = new ArrayList<CloseMigration.Member>();
        rows.add(m);
        rows.add(new CloseMigration.Member(m.accountRequestId(), "SYS", "0002", null, "LEGACY_LEFT"));
        for (int i = 2; i < 100; i++) rows.add(closure("absent-" + i, "REFUSED"));
        var command = new CloseMigration.Command("ORG", "batch", rows);
        var body = migrationJson.writeValueAsBytes(command);
        mvc.perform(post(url).contentType("application/json").content(body)).andExpect(status().is4xxClientError());
        mvc.perform(post(url)
                        .with(fromService(com.moduta.common.core.service.ServiceModule.TENANT))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post(url)
                        .with(fromService(
                                com.moduta.common.core.service.ServiceModule.INTEGRATION, new TenantId("002")))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_MIGRATION_SCOPE_MISMATCH"));
        mvc.perform(post(url)
                        .with(caller)
                        .contentType("application/json")
                        .content(
                                migrationJson.writeValueAsBytes(new CloseMigration.Command("ORG", "batch", List.of()))))
                .andExpect(status().isBadRequest());
        rows.add(m);
        mvc.perform(post(url)
                        .with(caller)
                        .contentType("application/json")
                        .content(migrationJson.writeValueAsBytes(command)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_BATCH_LIMIT_EXCEEDED"));
        mvc.perform(post(url)
                        .with(caller)
                        .contentType("application/json")
                        .content(migrationJson.writeValueAsBytes(
                                new CloseMigration.Command("wrong", "batch", List.of(m)))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_MIGRATION_SCOPE_MISMATCH"));
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        String first = null;
        for (int i = 0; i < 2; i++) {
            var result = mvc.perform(post(url)
                            .with(caller)
                            .contentType("application/json")
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.members.length()").value(100))
                    .andExpect(jsonPath("$.data.members[0].result").value("CLOSED"))
                    .andExpect(jsonPath("$.data.members[0].closeType").value("REQUEST_CLOSED"))
                    .andExpect(jsonPath("$.data.members[0].closedAt").isNotEmpty())
                    .andExpect(jsonPath("$.data.members[0].accountRequestId").value("request-001"))
                    .andExpect(jsonPath("$.data.members[0].issueSeq").hasJsonPath())
                    .andExpect(jsonPath("$.data.members[1].reason").value("REF_MISMATCH"))
                    .andExpect(jsonPath("$.data.members[1].closedAt").hasJsonPath())
                    .andExpect(jsonPath("$.data.members[2].reason").value("NOT_FOUND"))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            if (first == null) first = result;
            else
                assertThat(migrationJson.readTree(result).get("data"))
                        .isEqualTo(migrationJson.readTree(first).get("data"));
        }
        assertThat(submit("001", c).reason()).isEqualTo("ORG_EXCLUDED");
        signup.execute(request());
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-12'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"INVALID", "BIRTH_DATE_INVALID", "DUPLICATE"})
    @DisplayName("F-ACC-29 A1·E1 사전 검사에서 보류·거절된 회원은 검증된 등록 요청 번호로만 닫을 수 있다")
    void closeRegistrationProblem(String verdict, @Autowired CloseMigration close) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        jdbc.sql("UPDATE migration_match SET result=? WHERE tenant_id='001'")
                .param(verdict)
                .update();
        var wrong = batch(c, new RegisterMigration.Member("wrong", "SYS", "0001", null, "wrong-ref", null));
        assertThat(submit("001", wrong).reason()).isEqualTo("DATA_REF_MISMATCH");
        assertThat(submit("001", c).result()).isEqualTo("INVALID".equals(verdict) ? "REJECTED" : "HELD");
        var rows = close.execute(
                        "001",
                        new CloseMigration.Command(
                                "ORG",
                                "batch",
                                List.of(closure("wrong", "REFUSED"), closure("request-001", "REFUSED"))))
                .members();
        assertThat(rows.getFirst().reason()).isEqualTo("NOT_FOUND");
        assertThat(rows.getLast().closeType()).isEqualTo("REQUEST_CLOSED");
        assertThat(submit("001", c).reason()).isEqualTo("ORG_EXCLUDED");
    }

    @Test
    @DisplayName("F-ACC-29 A1 개시 뒤 PASS 보류는 요청만 닫고 정상 회원에게 직접 연결한 건은 유지한다")
    void revokeAfterOpen(@Autowired CloseMigration close) throws Exception {
        signup.execute(request());
        var held = roster("001", null, null);
        var linked = roster("002", "테스트", BIRTH_DATE);
        assertThat(submit("001", held).reason()).isEqualTo("PASS_REQUIRED");
        assertThat(submit("002", linked).result()).isEqualTo("LINKED");
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()").update();
        for (String tenant : List.of("001", "002")) {
            var row = close.execute(
                            tenant,
                            new CloseMigration.Command(
                                    "ORG", "batch", List.of(closure("request-" + tenant, "POST_OPEN_REVOKED"))))
                    .members()
                    .getFirst();
            if ("001".equals(tenant)) assertThat(row.closeType()).isEqualTo("REQUEST_CLOSED");
            else assertThat(row.reason()).isEqualTo("NOT_FIRST_LOGIN_PENDING");
        }
        assertThat(submit("002", linked).result()).isEqualTo("LINKED");
    }

    @Test
    @DisplayName("F-ACC-29 API-ACC-61·62 지역별 검증 후 같은 키는 가입 대기 응답을 유지하고 새 키로만 최신 연결을 조회한다")
    void migrationApi(@Autowired MockMvc mvc) throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var caller = fromService(com.moduta.common.core.service.ServiceModule.INTEGRATION, new TenantId("001"));
        var pre = new PrecheckMigration.Command(
                c.legacyOrgId(),
                c.serviceName(),
                c.closureRef(),
                c.closureConfirmedAt(),
                c.sourceVersion(),
                c.migrationRef(),
                List.of("SYS"),
                "s3://test/001/account/members/ORG/v1/B1/manifest.json");
        mvc.perform(post("/internal/account/migrations/prechecks")
                        .with(caller)
                        .contentType("application/json")
                        .content(migrationJson.writeValueAsBytes(pre)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DONE"));
        String url = "/internal/account/migrations/members";
        var body = migrationJson.writeValueAsBytes(c);
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(url)
                            .with(caller.idempotencyKey("batch1"))
                            .contentType("application/json")
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.members[0].result").value("WAITING"))
                    .andExpect(jsonPath("$.data.members[0].firstAcceptedAt").isNotEmpty())
                    .andExpect(jsonPath("$.data.members[0].userId").doesNotExist());
            if (i == 0) {
                Files.delete(memberFile(c));
                signup.execute(request());
            }
        }
        mvc.perform(post(url)
                        .with(caller.idempotencyKey("batch2"))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members[0].result").value("LINKED"))
                .andExpect(jsonPath("$.data.members[0].userId").isNotEmpty());
    }

    @Test
    @DisplayName("F-ACC-01·29 동의 미확정 중 들어온 신규 지역은 회원 번호를 받지 않고 가입 재개 후 연결된다")
    void migrationDuringConsent() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        var command = request();
        doThrow(RemoteCallException.noResponse("policy", new java.io.IOException()))
                .doAnswer(i -> {
                    PolicyClient.Request r = i.getArgument(0);
                    return ApiResponse.of(
                            new PolicyClient.Recorded(r.signupRequestId(), r.accountId(), "RECORDED", Instant.now()));
                })
                .when(policy)
                .record(any());
        assertThat(signup.execute(command).result()).isEqualTo("PENDING");
        assertThat(submit("001", c).result()).isEqualTo("WAITING");
        var id = signup.execute(command).userId();
        assertThat(submit("001", c).userId()).isEqualTo(id);
    }

    @Test
    @DisplayName("F-ACC-29 전화번호 단독 보류를 증빙 없이 DB에서 바로 연결할 수 없다")
    void passRequiredByDatabase() throws Exception {
        String id = signup.execute(request()).userId();
        submit("001", roster("001", null, null));
        assertThatThrownBy(() -> jdbc.sql("""
            UPDATE migration_request SET status='REGISTERED',account_id=?,final_result='LINKED',
                hold_reason=NULL,held_at=NULL WHERE tenant_id='001'
            """).param(id).update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(jdbc.sql("SELECT hold_reason FROM migration_request")
                        .query(String.class)
                        .single())
                .isEqualTo("PASS_REQUIRED");
    }

    @Test
    @DisplayName("F-ACC-29 철회한 미연결 원천은 암호문을 지우고 이후 가입으로 다시 열리지 않는다")
    void closedBeforeSignup() throws Exception {
        var c = roster("001", "테스트", BIRTH_DATE);
        submit("001", c);
        jdbc.sql("""
            UPDATE migration_request SET status='CLOSED',closed_at=now(),close_type='REQUEST_CLOSED',
                close_reason='REVOKED' WHERE tenant_id='001'
            """).update();
        signup.execute(request());
        assertThat(submit("001", c).result()).isEqualTo("CLOSED");
        assertThat(signupHolds()).isEmpty();
        assertThat(jdbc.sql("""
            SELECT count(*) FROM migration_source WHERE is_closed AND account_id IS NULL
                AND phone_cipher IS NULL AND name_cipher IS NULL AND birth_date_cipher IS NULL
            """).query(Integer.class).single()).isOne();
    }

    private static final String BIRTH_DATE = "2000-02-29";
    private static final String PHONE = "01000000001";
    private final String password = "New!1x" + UUID.randomUUID();

    @BeforeEach
    void setup() {
        when(octomo.arrived(anyString(), anyString())).thenReturn(true);
        when(policy.record(any())).thenAnswer(i -> {
            PolicyClient.Request req = i.getArgument(0);
            return ApiResponse.of(
                    new PolicyClient.Recorded(req.signupRequestId(), req.accountId(), "RECORDED", Instant.now()));
        });
    }

    private SignupCitizen.Command request() {
        var id = start.execute("+82 10-0000-0001").verificationId();
        return signupCommand(PHONE, id, "Demo001");
    }

    private SignupCitizen.Command signupCommand(String number, String id, String loginId) {
        var proof = phone.execute(number, id);
        return new SignupCitizen.Command(
                Objects.requireNonNull(proof.signupProof()),
                number,
                loginId,
                password,
                "테스트",
                BIRTH_DATE,
                new SignupCitizen.Consent(
                        "PHONE",
                        Objects.requireNonNull(proof.flowId()),
                        "show",
                        List.of(new PolicyClient.Choice("version", "TERMS_OF_SERVICE", true))));
    }

    private static final Instant SIGNING_END = Instant.parse("2035-01-01T00:00:00Z");

    @MockitoSpyBean
    com.moduta.account.domain.SessionStore sessionStore;

    @Test
    @DisplayName("F-ACC-03 로그인 반환 전 서명키가 만료되면 토큰을 반환하지 않는다")
    void signingExpiresDuringLogin() {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        doReturn(SIGNING_END.minusSeconds(10)).when(clock).instant();
        doAnswer(call -> {
                    var value = call.callRealMethod();
                    doReturn(SIGNING_END).when(clock).instant();
                    return value;
                })
                .when(audit)
                .record(any(), any());
        assertThatThrownBy(() -> login.execute(new LoginCitizen.Command("demo001", password, false)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_SESSION_NOT_ISSUED));
        verify(sessionStore, atLeastOnce()).find(id, false);
    }

    @Test
    @DisplayName("F-ACC-04 토큰 재발급 반환 직전 서명키가 만료되면 갱신 결과를 거절한다")
    void signingExpiresDuringRefresh() {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        doReturn(SIGNING_END.minusSeconds(10)).when(clock).instant();
        var original = Objects.requireNonNull(login.execute(new LoginCitizen.Command("demo001", password, false))
                .session());
        doCallRealMethod()
                .doAnswer(call -> {
                    var value = call.callRealMethod();
                    doReturn(SIGNING_END).when(clock).instant();
                    return value;
                })
                .when(sessionStore)
                .find(id, false);
        assertThatThrownBy(() -> tokens.execute(original.getRefreshToken()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_SESSION_NOT_ISSUED));
    }

    @Test
    @DisplayName("F-ACC-19 서명 공개키 제공 긴급 폐기 직전 시작된 로그인이 마지막 조회 뒤 저장되지 않는다")
    void lateLoginAfterRevocation(@Autowired RevokeSigningSessions revoke) {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        doAnswer(call -> {
                    // 로그인 준비 뒤의 DB 시각을 폐기 경계로 잡는다.
                    var cutoff = jdbc.sql("SELECT clock_timestamp()")
                            .query(java.sql.Timestamp.class)
                            .single()
                            .toInstant();
                    revoke.execute(cutoff);
                    revoke.execute(cutoff.minusSeconds(2));
                    return call.callRealMethod();
                })
                .doCallRealMethod()
                .when(replica)
                .prepare(eq(id), anyLong());
        var command = new LoginCitizen.Command("demo001", password, false);
        assertThatThrownBy(() -> login.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_SESSION_NOT_ISSUED));
        assertThat(jdbc.sql("SELECT count(*) FROM login_session")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM session_sync")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-02'")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(login.execute(command).result()).isEqualTo("LOGGED_IN");
    }

    @Test
    @DisplayName("F-ACC-19 서명 공개키 제공 긴급 폐기는 저장 중인 로그인 커밋을 기다린 뒤 그 세션도 종료한다")
    void revokeWaitsForLoginCommit(@Autowired RevokeSigningSessions revoke) throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var cutoff = jdbc.sql("SELECT clock_timestamp()")
                .query(java.sql.Timestamp.class)
                .single()
                .toInstant();
        var started = cutoff.minusSeconds(10);
        var session = new com.moduta.account.domain.SessionStore.Replacement(
                UUID.randomUUID().toString(), "a".repeat(64), started, started.plusSeconds(3600));
        try (var worker = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var pending = new TransactionTemplate(transactions).execute(status -> {
                var current = sessionStore.find(id, true).orElseThrow();
                sessionStore.checkRevocation(started);
                sessionStore.replace(current, session);
                var run = worker.submit(() -> revoke.execute(cutoff));
                org.awaitility.Awaitility.await()
                        .atMost(Duration.ofSeconds(10))
                        .until(() -> jdbc.sql("""
                                SELECT EXISTS (SELECT FROM pg_locks
                                    WHERE locktype='advisory' AND classid=1901 AND objid=1
                                    AND mode='ExclusiveLock' AND NOT granted)
                                """).query(Boolean.class).single());
                return run;
            });
            Objects.requireNonNull(pending).get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(jdbc.sql("SELECT count(*) FROM login_session WHERE account_id=?")
                        .param(id)
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql(
                                "SELECT payload->>'sessionId' FROM outbox_event WHERE event_type='EV-ACC-02' AND message_key=?")
                        .param(id)
                        .query(String.class)
                        .list())
                .containsExactly(session.sessionId());
    }

    private void rotatePhoneKey() {
        jdbc.sql("SET CONSTRAINTS fk_citizen_profile_phone_key_epoch DEFERRED").update();
        jdbc.sql("UPDATE phone_key_epoch SET key_version=2").update();
        doReturn(2L).when(data).version("phone");
        jdbc.sql("UPDATE citizen_profile SET phone_key=?,phone_key_version=2 WHERE phone_key=?")
                .params(data.digest("phone", 2, PHONE), data.digest("phone", 1, PHONE))
                .update();
        jdbc.sql("SET CONSTRAINTS fk_citizen_profile_phone_key_epoch IMMEDIATE").update();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-01 시민 전화번호 회원가입 문자 조회 전이나 도중에 검색 키가 교체돼도 발급 기준으로 한 번만 인증한다")
    void phoneVerificationAcrossRotation(boolean duringLookup) {
        var challenge = start.execute(PHONE);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            if (duringLookup) {
                when(octomo.arrived(eq(PHONE), anyString())).thenAnswer(call -> {
                    rotatePhoneKey();
                    return true;
                });
            } else rotatePhoneKey();
            var result = phone.execute(PHONE, challenge.verificationId());
            assertThat(result.result()).isEqualTo("VERIFIED");
            assertThat(phone.execute(PHONE, challenge.verificationId()).result())
                    .isEqualTo("CODE_UNUSABLE");
            assertThat(jdbc.sql("SELECT attempt_count FROM phone_challenge WHERE used_at IS NOT NULL")
                            .query(Integer.class)
                            .single())
                    .isZero();
            assertThat(jdbc.sql("SELECT subject_key FROM signup_proof")
                            .query(String.class)
                            .single())
                    .isEqualTo(data.digest("phone", 2, PHONE));
        });
    }

    @Test
    @DisplayName("F-ACC-01 시민 전화번호 회원가입 자정 뒤 재요청은 교체 전 키로 발급한 유효한 문자를 무효화한다")
    void invalidateChallengeAcrossMidnightAndRotation() {
        ZoneId korea = ZoneId.of("Asia/Seoul");
        Instant midnight = LocalDate.now(korea).plusDays(2).atStartOfDay(korea).toInstant();
        doReturn(midnight.minusSeconds(120)).when(clock).instant();
        var old = start.execute(PHONE);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            rotatePhoneKey();
            doReturn(midnight.plusSeconds(30)).when(clock).instant();
            var next = start.execute(PHONE);
            assertThat(next.resendAvailableAt()).isEqualTo(midnight.plusSeconds(90));
            assertThat(phone.execute(PHONE, old.verificationId()).result()).isEqualTo("CODE_UNUSABLE");
            assertThat(jdbc.sql(
                                    "SELECT invalidated_at IS NOT NULL AND message_cipher IS NULL FROM phone_challenge WHERE challenge_id=?")
                            .param(old.verificationId())
                            .query(Boolean.class)
                            .single())
                    .isTrue();
            assertThat(phone.execute(PHONE, next.verificationId()).result()).isEqualTo("VERIFIED");
        });
        verify(octomo, times(1)).arrived(eq(PHONE), anyString());
    }

    @Test
    @DisplayName("F-ACC-01 시민 전화번호 회원가입 문자 발급 이력이 없는 키로 만든 이전 가입 증표도 같은 번호에서만 무효화한다")
    void invalidateProofAcrossTwoRotations() {
        Instant now = Instant.now();
        doReturn(now).when(clock).instant();
        var old = start.execute(PHONE);
        String otherNumber = "01000000002";
        var other = start.execute(otherNumber);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            rotatePhoneKey();
            var first = phone.execute(PHONE, old.verificationId());
            var untouched = phone.execute(otherNumber, other.verificationId());
            // v2로는 증표만 발급했고 다음 키는 연속 번호가 아니다.
            jdbc.sql("UPDATE phone_key_epoch SET key_version=4").update();
            doReturn(4L).when(data).version("phone");
            doReturn(now.plusSeconds(61)).when(clock).instant();
            var latest = request();
            assertThat(jdbc.sql("SELECT status FROM signup_proof WHERE flow_id=?")
                            .param(first.flowId())
                            .query(String.class)
                            .single())
                    .isEqualTo("INVALID");
            assertThat(jdbc.sql("SELECT status FROM signup_proof WHERE flow_id=?")
                            .param(untouched.flowId())
                            .query(String.class)
                            .single())
                    .isEqualTo("ISSUED");
            var consent = new SignupCitizen.Consent(
                    "PHONE",
                    Objects.requireNonNull(first.flowId()),
                    "show",
                    List.of(new PolicyClient.Choice("version", "TERMS_OF_SERVICE", true)));
            rejectSignup(
                    new SignupCitizen.Command(
                            Objects.requireNonNull(first.signupProof()),
                            PHONE,
                            "Demo001",
                            password,
                            "테스트",
                            BIRTH_DATE,
                            consent),
                    ACC_SIGNUP_PROOF_INVALID);
            assertThat(signup.execute(latest).result()).isEqualTo("COMPLETED");
        });
        verify(policy, times(1)).record(any());
    }

    @Test
    @DisplayName("F-ACC-01 시민 전화번호 회원가입 버전 참조가 없는 기존 증표도 검색 키 교체 후 같은 번호로만 제출할 수 있다")
    void legacyProofAcrossRotation() {
        var command = request();
        jdbc.sql("UPDATE signup_proof SET identity_cipher=NULL WHERE proof_type='PHONE'")
                .update();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            rotatePhoneKey();
            var other = new SignupCitizen.Command(
                    command.signupProof(),
                    "01000000002",
                    command.loginId(),
                    password,
                    command.name(),
                    command.birthDate(),
                    command.consent());
            rejectSignup(other, ACC_SIGNUP_PROOF_INVALID);
            assertThat(signup.execute(command).result()).isEqualTo("COMPLETED");
        });
    }

    enum ProofStage {
        ISSUED,
        IN_USE,
        USED
    }

    @ParameterizedTest
    @EnumSource(ProofStage.class)
    @DisplayName("F-ACC-01 시민 전화번호 회원가입 키 교체 후 증표 제출·미확정 재시도·완료 조회를 보존한다")
    void proofAcrossRotation(ProofStage stage) {
        var command = request();
        if (stage == ProofStage.IN_USE) {
            doThrow(RemoteCallException.noResponse("policy", new java.io.IOException()))
                    .doAnswer(call -> {
                        PolicyClient.Request req = call.getArgument(0);
                        return ApiResponse.of(new PolicyClient.Recorded(
                                req.signupRequestId(), req.accountId(), "RECORDED", Instant.now()));
                    })
                    .when(policy)
                    .record(any());
        }
        var previous = stage == ProofStage.ISSUED ? null : signup.execute(command);
        if (stage == ProofStage.IN_USE) assertThat(previous.result()).isEqualTo("PENDING");
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            rotatePhoneKey();
            var result = signup.execute(command);
            assertThat(result.result()).isEqualTo("COMPLETED");
            if (previous != null) assertThat(result.signupRequestId()).isEqualTo(previous.signupRequestId());
            if (stage == ProofStage.USED) assertThat(result.recoveryCode()).isNull();
            assertThat(jdbc.sql("SELECT phone_key FROM citizen_profile")
                            .query(String.class)
                            .single())
                    .isEqualTo(data.digest("phone", 2, PHONE));
        });
        verify(policy, times(stage == ProofStage.IN_USE ? 2 : 1)).record(any());
    }

    @Test
    @DisplayName("F-ACC-18 지자체 MASTER 발급 E1 요청자·지자체 번호·담당자 이름 오류는 계정과 발급 이력을 남기지 않는다")
    void masterInvalidInput(@Autowired IssueTenantMaster issue) {
        centralMaster();
        rejectMaster(issue, new IssueTenantMaster.Command("000", "담당자", "central"), ACC_INVALID_REQUEST);
        rejectMaster(issue, new IssueTenantMaster.Command("001", "담당자", "missing"), ACC_REQUESTER_INVALID);
        rejectMaster(issue, new IssueTenantMaster.Command("001", "김", "central"), ACC_MANAGER_NAME_INVALID);
        assertThat(jdbc.sql("SELECT count(*) FROM account WHERE role_code='TENANT_MASTER'")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM staff_request")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    private void centralMaster() {
        jdbc.sql(
                        "INSERT INTO account(account_id,role_code,status,login_id) VALUES ('central','CENTRAL_MASTER','ACTIVE','central_master')")
                .update();
    }

    private void rejectMaster(
            IssueTenantMaster issue, IssueTenantMaster.Command command, com.moduta.account.domain.AccountError error) {
        assertThatThrownBy(() -> issue.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(error));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-18 지자체 MASTER 발급 E2 운영 종료 뒤에는 신규 발급과 기존 계정 조회 모두 거절한다")
    void masterEndedTenant(boolean alreadyIssued, @Autowired IssueTenantMaster issue) {
        centralMaster();
        var command = new IssueTenantMaster.Command("001", "담당자", "central");
        if (alreadyIssued) issue.execute(command);
        jdbc.sql("""
                INSERT INTO tenant_followup(tenant_id,applied_no,latest_no,is_ready_confirmed,ended_at)
                VALUES ('001',1,1,false,now()) ON CONFLICT(tenant_id) DO UPDATE SET ended_at=now()
                """).update();
        rejectMaster(issue, command, ACC_TENANT_ENDED);
        int expected = alreadyIssued ? 1 : 0;
        assertThat(jdbc.sql("SELECT count(*) FROM account WHERE role_code='TENANT_MASTER'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(expected);
        assertThat(jdbc.sql("SELECT count(*) FROM staff_request")
                        .query(Integer.class)
                        .single())
                .isEqualTo(expected);
    }

    @MockitoSpyBean
    Clock clock;

    @Test
    @DisplayName("F-ACC-01 시민 전화번호 회원가입 E2 열 번째 문자 요청 뒤 한국 자정까지 남은 초를 안내한다")
    void dailyLimit(@Autowired MockMvc mvc) throws Exception {
        Instant noon = Instant.parse("2026-12-23T03:00:00Z");
        for (int i = 9; i > 0; i--) {
            doReturn(noon.minusSeconds(60L * i)).when(clock).instant();
            start.execute(PHONE);
        }
        doReturn(noon).when(clock).instant();
        var tenth = start.execute(PHONE);
        Instant midnight = Instant.parse("2026-12-23T15:00:00Z");
        assertThat(tenth.resendAvailableAt()).isEqualTo(midnight);
        doReturn(noon.plusMillis(500)).when(clock).instant();
        expectRetryAfter(mvc, 43200);
        doReturn(midnight).when(clock).instant();
        assertThat(start.execute(PHONE).resendAvailableAt()).isEqualTo(midnight.plusSeconds(60));
    }

    @Test
    @DisplayName("F-ACC-01 시민 전화번호 회원가입 E2 키 교체 전 만료된 문자도 당일 10회 한도에 포함한다")
    void dailyLimitAcrossRotation() {
        Instant noon = Instant.parse("2026-12-23T03:00:00Z");
        for (int i = 9; i > 0; i--) {
            doReturn(noon.minusSeconds(600L * i)).when(clock).instant();
            start.execute(PHONE);
        }
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            rotatePhoneKey();
            doReturn(noon).when(clock).instant();
            assertThat(start.execute(PHONE).resendAvailableAt()).isEqualTo(Instant.parse("2026-12-23T15:00:00Z"));
            doReturn(noon.plusSeconds(61)).when(clock).instant();
            assertThatThrownBy(() -> start.execute(PHONE))
                    .isInstanceOf(StartPhoneChallenge.ResendLimitedException.class);
        });
    }

    @Test
    @DisplayName("F-ACC-01 시민 전화번호 회원가입 E2 전화번호 검색 키 교체 뒤에도 이전 요청의 대기 시간을 지킨다")
    void resendAfterKeyRotation() {
        doReturn(Instant.parse("2026-12-23T03:00:00Z")).when(clock).instant();
        start.execute(PHONE);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.sql("UPDATE phone_key_epoch SET key_version=2").update();
            doReturn(2L).when(data).version("phone");
            assertThatThrownBy(() -> start.execute(PHONE))
                    .isInstanceOf(StartPhoneChallenge.ResendLimitedException.class);
        });
    }

    @Test
    @DisplayName("F-ACC-01 시민 전화번호 회원가입 E2 한국 자정이 지나도 재요청 간격 60초를 지킨다")
    void resendAcrossMidnight(@Autowired MockMvc mvc) throws Exception {
        Instant previous = Instant.parse("2026-12-23T14:59:30Z");
        doReturn(previous).when(clock).instant();
        start.execute(PHONE);
        doReturn(previous.plusMillis(30500)).when(clock).instant();
        expectRetryAfter(mvc, 30);
        doReturn(previous.plusSeconds(60)).when(clock).instant();
        start.execute(PHONE);
    }

    private void expectRetryAfter(MockMvc mvc, int seconds) throws Exception {
        mvc.perform(post("/account/signups/phone-challenges")
                        .with(fromGateway())
                        .contentType("application/json")
                        .content("""
                                {"phone":"010-0000-0001"}
                                """))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("ACC_CODE_RESEND_LIMITED"))
                .andExpect(header().string("Retry-After", Integer.toString(seconds)));
    }

    @Test
    @DisplayName("F-ACC-18 지자체 MASTER 발급을 다시 요청해도 발급 이력은 하나이고 임시 비밀번호를 다시 주지 않는다")
    void issueTenantMasterOnce(@Autowired IssueTenantMaster issue) {
        centralMaster();
        var first = issue.execute(new IssueTenantMaster.Command("001", "담당자", "central"));
        var repeated = issue.execute(new IssueTenantMaster.Command("001", "다른이름", "central"));
        assertThat(first.result()).isEqualTo("ISSUED");
        assertThat(first.temporaryPassword()).isNotBlank();
        assertThat(repeated.result()).isEqualTo("ALREADY_EXISTS");
        assertThat(repeated.accountId()).isEqualTo(first.accountId());
        assertThat(repeated.temporaryPassword()).isNull();
        assertThat(jdbc.sql("""
                SELECT target_id FROM staff_request WHERE function_code='F-ACC-18' AND action='ISSUE_MASTER'
                AND tenant_id='001' AND request_id=tenant_id AND actor_id='central' AND status='DONE'
                """).query(String.class).list()).containsExactly(first.accountId());
    }

    @Test
    @DisplayName("F-ACC-01 동일 전화번호는 재요청을 제한하고 미도착은 소진하지 않고 인증은 한 번만 한다")
    void verifyPhone() {
        var c = start.execute(PHONE);
        assertThatThrownBy(() -> start.execute(PHONE))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_CODE_RESEND_LIMITED));
        when(octomo.arrived(PHONE, c.message())).thenReturn(false, true);
        assertThat(phone.execute(PHONE, c.verificationId()).result()).isEqualTo("PENDING");
        assertThat(phone.execute(PHONE, c.verificationId()).result()).isEqualTo("VERIFIED");
        assertThat(phone.execute(PHONE, c.verificationId()).result()).isEqualTo("CODE_UNUSABLE");
        assertThat(jdbc.sql("SELECT message_cipher IS NULL AND attempt_count=0 FROM phone_challenge")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Autowired
    JsonMapper json;

    @Autowired
    MockMvc signupMvc;

    private org.springframework.test.web.servlet.ResultActions submit(String body) throws Exception {
        return signupMvc.perform(post("/account/signups/phone")
                .with(fromGateway())
                .contentType("application/json")
                .content(body));
    }

    @Test
    @DisplayName("F-ACC-01 API-ACC-04 생년월일이 없거나 잘못되면 증표를 소비하거나 가입·동의를 기록하지 않는다")
    void invalidBirthDate() throws Exception {
        var body = json.valueToTree(request()).asObject();
        body.remove("birthDate");
        invalidSignup(body.toString());
        body.putNull("birthDate");
        invalidSignup(body.toString());
        for (var date : List.of("", " ", "2000-2-29", "20000229", "2000/02/29", "1900-02-29", "2000-04-31")) {
            body.put("birthDate", date);
            invalidSignup(body.toString());
        }
        assertThat(jdbc.sql("SELECT status FROM signup_proof")
                        .query(String.class)
                        .single())
                .isEqualTo("ISSUED");
        assertThat(jdbc.sql("SELECT count(*) FROM account").query(Integer.class).single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM citizen_profile")
                        .query(Integer.class)
                        .single())
                .isZero();
        verifyNoInteractions(policy);
    }

    private void invalidSignup(String body) throws Exception {
        submit(body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
    }

    @Test
    @DisplayName("F-ACC-01 API-ACC-04 윤일 가입 시 이름과 생년월일을 따로 대조하고 원문을 외부에 보내지 않는다")
    void protectedBirthDate() throws Exception {
        var command = request();
        var body = json.valueToTree(command).asObject();
        body.put("phone", "+82 10-0000-0001");
        var response = submit(body.toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("COMPLETED"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(response).doesNotContain(BIRTH_DATE, "birthDate");
        assertThat(command.toString()).doesNotContain(BIRTH_DATE);
        var sent = org.mockito.ArgumentCaptor.forClass(PolicyClient.Request.class);
        verify(policy).record(sent.capture());
        assertThat(json.writeValueAsString(sent.getValue())).doesNotContain(BIRTH_DATE, "birthDate");
        assertThat(jdbc.sql("SELECT payload::text FROM outbox_event")
                        .query(String.class)
                        .list())
                .allSatisfy(payload -> assertThat(payload).doesNotContain(BIRTH_DATE, "birthDate"));
        var id = sent.getValue().accountId();
        var profile = jdbc.sql("SELECT * FROM citizen_profile WHERE account_id=?")
                .param(id)
                .query()
                .singleRow();
        assertThat(profile.get("identity_key_source")).isEqualTo("PHONE_NAME");
        assertThat(profile.get("identity_key")).isEqualTo(data.digest("identity", 1, "PHONE_NAME", PHONE, "테스트"));
        assertThat(profile.get("birth_date_key_version")).isEqualTo(1L);
        assertThat(profile.get("birth_date_key"))
                .isEqualTo(data.digest("birth-date", 1, "PHONE_BIRTH_DATE", PHONE, BIRTH_DATE));
        var cipher = (byte[]) profile.get("birth_date_cipher");
        assertThat(data.open("citizen_profile", id, "birth_date_cipher", cipher))
                .isEqualTo(BIRTH_DATE);
        assertThatThrownBy(() -> data.open("citizen_profile", id, "name_cipher", cipher))
                .isInstanceOf(BusinessException.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-01 A2·A3·E4 생년월일이 없던 신청은 사용 중일 때만 거절하고 완료 재조회는 유지한다")
    void legacyApplication(boolean pending) {
        if (pending)
            doThrow(RemoteCallException.noResponse("policy", new java.io.IOException()))
                    .when(policy)
                    .record(any());
        var command = request();
        var first = signup.execute(command);
        jdbc.sql("UPDATE citizen_profile SET birth_date_cipher=NULL, birth_date_key=NULL, birth_date_key_version=NULL")
                .update();
        if (pending) {
            rejectSignup(command, ACC_SIGNUP_PROOF_INVALID);
            assertThat(jdbc.sql("SELECT status FROM signup_proof")
                            .query(String.class)
                            .single())
                    .isEqualTo("IN_USE");
        } else {
            var again = signup.execute(command);
            assertThat(again.userId()).isNotNull().isEqualTo(first.userId());
            assertThat(again.recoveryCode()).isNull();
        }
        verify(policy).record(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-01 생년월일 키가 없거나 이름 키와 같으면 가입을 취소하고 같은 증표로 다시 받을 수 있다")
    void invalidBirthDateKey(boolean duplicate, @Autowired ConfigurableEnvironment env) throws Exception {
        var command = request();
        var config = new HashMap<String, Object>();
        config.put("moduta.account.protection.birth-date.version", "2");
        if (duplicate) {
            String identity = env.getRequiredProperty("moduta.account.protection.identity.keys.1");
            config.put("moduta.account.protection.birth-date.keys.2", identity.replace("=", ""));
        }
        var source = new MapPropertySource("birth-date-key-test", config);
        env.getPropertySources().addFirst(source);
        try {
            submit(json.writeValueAsString(command))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
            assertThat(jdbc.sql("SELECT count(*) FROM account")
                            .query(Integer.class)
                            .single())
                    .isZero();
            assertThat(jdbc.sql("SELECT status FROM signup_proof")
                            .query(String.class)
                            .single())
                    .isEqualTo("ISSUED");
            verifyNoInteractions(policy);
        } finally {
            env.getPropertySources().remove(source.getName());
        }
        assertThat(signup.execute(command).result()).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("F-ACC-01 A2·A3 같은 가입을 동시에 제출해도 회원과 가입 요청을 하나만 만들고 복구 코드를 한 번만 준다")
    void concurrentSignup() {
        var command = request();
        var results = ConcurrentCalls.twice(() -> signup.execute(command));
        assertThat(results).allSatisfy(outcome -> {
            assertThat(outcome.error()).isNull();
            assertThat(outcome.value().result()).isEqualTo("COMPLETED");
        });
        var first = results.getFirst().value();
        var second = results.getLast().value();
        assertThat(first.userId()).isNotNull().isEqualTo(second.userId());
        assertThat(first.signupRequestId()).isEqualTo(second.signupRequestId());
        assertThat(results).filteredOn(r -> r.value().recoveryCode() != null).hasSize(1);
        assertThat(jdbc.sql("SELECT count(*) FROM recovery_code WHERE account_id=?")
                        .param(first.userId())
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("""
            SELECT payload->>'action' FROM outbox_event
            WHERE event_type='EV-ACC-06' AND payload->>'targetAccountId'=?
            """).param(first.userId()).query(String.class).list())
                .containsExactly("SIGNUP_COMPLETED");
        assertThat(jdbc.sql("SELECT count(*) FROM citizen_profile")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-01 E4 만료된 발급 증표로는 가입을 시작하지 않는다")
    void expiredProof() {
        var command = request();
        jdbc.sql("UPDATE signup_proof SET expires_at=now()-interval '1 second'").update();
        rejectSignup(command, ACC_SIGNUP_PROOF_INVALID);
        verifyNoInteractions(policy);
    }

    @Test
    @DisplayName("F-ACC-01 A3·E4 가입 완료 후 24시간이 지나면 재조회를 거절한다")
    void completedProofExpires() {
        var command = request();
        signup.execute(command);
        jdbc.sql("UPDATE account SET joined_at=now()-interval '24 hours'").update();
        rejectSignup(command, ACC_SIGNUP_PROOF_INVALID);
        verify(policy).record(any());
    }

    @Test
    @DisplayName("F-ACC-01 E1·E4 탈퇴 처리 중에는 완료 재조회와 같은 번호의 새 가입을 모두 거절한다")
    void withdrawingMember() {
        var command = request();
        var id = Objects.requireNonNull(signup.execute(command).userId());
        jdbc.sql("UPDATE account SET status='WITHDRAWING' WHERE account_id=?")
                .param(id)
                .update();
        rejectSignup(command, ACC_SIGNUP_PROOF_INVALID);
        var fresh = anotherProof(id);
        rejectSignup(fresh, ACC_PHONE_UNAVAILABLE);
        rejectSignup(fresh, ACC_SIGNUP_PROOF_INVALID);
        verify(policy).record(any());
    }

    @Test
    @DisplayName("F-ACC-01 E7 아이디가 이미 쓰이면 생년월일을 저장하지 않고 증표를 유지한다")
    void takenLoginId() {
        var command = request();
        jdbc.sql("""
                INSERT INTO account(account_id,role_code,status,login_id,password_hash)
                VALUES ('existing','CITIZEN','ACTIVE','demo001','$argon2id$v=19$fixture')
                """).update();
        rejectSignup(command, ACC_LOGIN_ID_TAKEN);
        assertThat(jdbc.sql("SELECT status FROM signup_proof")
                        .query(String.class)
                        .single())
                .isEqualTo("ISSUED");
        assertThat(jdbc.sql("SELECT count(*) FROM citizen_profile")
                        .query(Integer.class)
                        .single())
                .isZero();
        verifyNoInteractions(policy);
    }

    @Test
    @DisplayName("F-ACC-01 동의 응답 유실 뒤 같은 요청을 이어가고 복구 코드는 한 번만 공개한다")
    void pending() throws Exception {
        var command = request();
        doThrow(RemoteCallException.noResponse("policy", new java.io.IOException()))
                .doAnswer(i -> {
                    PolicyClient.Request req = i.getArgument(0);
                    return ApiResponse.of(new PolicyClient.Recorded(
                            req.signupRequestId(), req.accountId(), "RECORDED", Instant.now()));
                })
                .when(policy)
                .record(any());
        var first = signup.execute(command);
        assertThat(first.result()).isEqualTo("PENDING");
        assertThatThrownBy(() -> availability.execute(PHONE))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_SIGNUP_IN_PROGRESS));
        var changed = json.valueToTree(command).asObject();
        changed.put("birthDate", "2000-02-28");
        submit(changed.toString())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_SIGNUP_PROOF_INVALID"));
        verify(policy).record(any());
        assertThat(jdbc.sql("SELECT status FROM account").query(String.class).single())
                .isEqualTo("JOINING");
        doReturn(2L).when(data).version("birth-date");
        var next = signup.execute(command);
        assertThat(next.signupRequestId()).isEqualTo(first.signupRequestId());
        assertThat(next.recoveryCode()).isNotBlank();
        assertThat(signup.execute(command).recoveryCode()).isNull();
        verify(policy, times(2)).record(any());
    }

    @Test
    @DisplayName("F-ACC-01 필수 동의 최종 거절은 미완료 계정과 전화번호를 정리한다")
    void rejected() {
        doThrow(RemoteCallException.error("policy", 409, "POL_REQUIRED_NOT_AGREED"))
                .when(policy)
                .record(any());
        var command = request();
        assertThatThrownBy(() -> signup.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_CONSENT_REJECTED));
        assertThat(jdbc.sql("SELECT count(*) FROM account").query(Integer.class).single())
                .isZero();
        assertThat(jdbc.sql("SELECT event_type FROM outbox_event")
                        .query(String.class)
                        .single())
                .isEqualTo("EV-ACC-01");
    }

    @Test
    @DisplayName("F-ACC-01·34 실제 가입 코드 교체는 한 번만 원문을 주고, 갱신은 로그인 시각을 연장하지 않는다")
    void reissueSignupCode(
            @Autowired ReauthenticateCitizen reauth,
            @Autowired ReissueRecoveryCode reissue,
            @Autowired com.moduta.account.domain.PersonalData data) {
        var member = signup.execute(request());
        String id = Objects.requireNonNull(member.userId());
        var session = Objects.requireNonNull(login.execute(new LoginCitizen.Command("demo001", password, true))
                .session());
        var user = jdbc.sql("SELECT session_id,session_version FROM login_session WHERE account_id=?")
                .param(id)
                .query((r, n) ->
                        new CurrentUser(id, UserRole.CITIZEN, null, r.getString(1), r.getLong(2), "NORMAL", null, null))
                .single();
        var proof = reauth.execute(user, new ReauthenticateCitizen.Command("REISSUE", password, null));
        var command = new ReissueRecoveryCode.Command(proof.reauthProof());
        var key = IdempotencyKey.of("replace", RequestActor.user(id), null, Map.of());
        doThrow(new IllegalStateException("outbox unavailable"))
                .doCallRealMethod()
                .when(outbox)
                .add(argThat(event -> "account-security-changed".equals(event.topic())));
        assertThatThrownBy(() -> reissue.execute(user, key, command)).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.sql("SELECT count(*) FROM recovery_code WHERE account_id=? AND code_hash IS NOT NULL")
                        .param(id)
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM security_ticket WHERE account_id=? AND stage='REAUTH'")
                        .param(id)
                        .query(Integer.class)
                        .single())
                .isOne();
        var results = ConcurrentCalls.twice(() -> reissue.execute(user, key, command));
        assertThat(results)
                .allMatch(r -> r.error() == null && r.value().result().equals("REISSUED"));
        assertThat(results).filteredOn(r -> r.value().recoveryCode() != null).hasSize(1);
        String code = results.stream()
                .map(r -> r.value().recoveryCode())
                .filter(Objects::nonNull)
                .findFirst()
                .orElseThrow();
        assertThat(code).isNotBlank().isNotEqualTo(member.recoveryCode());
        assertThat(reissue.execute(user, key, command).recoveryCode()).isNull();
        assertThat(jdbc.sql("""
            SELECT count(*) FROM recovery_code WHERE account_id=? AND revoked_at IS NOT NULL
            AND code_hash IS NULL AND code_hash_version IS NULL
            """).param(id).query(Integer.class).single()).isOne();
        assertThat(jdbc.sql(
                                "SELECT code_id,code_hash,code_hash_version FROM recovery_code WHERE account_id=? AND code_hash IS NOT NULL")
                        .param(id)
                        .query((r, n) ->
                                r.getString(2).equals(data.digest("recovery", r.getLong(3), id, r.getString(1), code)))
                        .single())
                .isTrue();
        assertThat(jdbc.sql("""
            SELECT count(*) FROM outbox_event WHERE (event_type='EV-ACC-06' AND payload->>'action'='RECOVERY_CODE_REISSUED')
            OR (event_type='EV-ACC-11' AND payload->'params'->>'action'='RECOVERY_CODE_REISSUED')
            """).query(Integer.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("""
            SELECT payload::text FROM outbox_event UNION ALL SELECT response_body::text FROM idempotency_key
            WHERE api_id='API-ACC-84'
            """).query(String.class).list())
                .allSatisfy(body -> assertThat(body).doesNotContain(code, command.reauthProof()));
        var another = reauth.execute(user, new ReauthenticateCitizen.Command("REISSUE", password, null));
        jdbc.sql("UPDATE login_session SET login_at=now()-interval '11 minutes' WHERE account_id=?")
                .param(id)
                .update();
        tokens.execute(session.getRefreshToken());
        assertThatThrownBy(() -> reissue.execute(
                        user,
                        IdempotencyKey.of("late", RequestActor.user(id), null, Map.of()),
                        new ReissueRecoveryCode.Command(another.reauthProof())))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_RECENT_LOGIN_REQUIRED));
    }

    @Test
    @DisplayName("F-ACC-03·04·05 토큰 재사용은 원래 세션만 끝내고 새 로그인은 유지한다")
    void session() {
        signup.execute(request());
        var command = new LoginCitizen.Command("demo001", password, true);
        var session = Objects.requireNonNull(login.execute(command).session());
        assertThat(session.getSessionAbsoluteExpiresAt()).isAfter(Instant.now().plus(Duration.ofDays(13)));
        String token = session.getRefreshToken();
        tokens.execute(token);
        assertThatThrownBy(() -> tokens.execute(token))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_TOKEN_REUSED));
        var other = Objects.requireNonNull(login.execute(command).session());
        assertThatThrownBy(() -> tokens.execute(token))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_TOKEN_INVALID));
        assertThat(logout.execute(new LogoutSession.Logout(session.getAccessToken(), null)))
                .isEqualTo("NOT_CURRENT");
        assertThat(logout.execute(new LogoutSession.Logout(other.getAccessToken(), null)))
                .isEqualTo("ENDED");
    }

    @MockitoSpyBean
    SessionReplica replica;

    @MockitoSpyBean
    LoginAudit audit;

    @Test
    @DisplayName("F-ACC-04 E4·F-ACC-05 로그아웃 재발급 응답을 잃어도 유효한 원래 Access 토큰으로 세션을 종료한다")
    void logoutWithOriginalAccessAfterLostRefreshResponse(@Autowired MockMvc mvc) throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var session = Objects.requireNonNull(login.execute(new LoginCitizen.Command("demo001", password, false))
                .session());
        var current = jdbc.sql("SELECT session_id FROM login_session WHERE account_id=?")
                .param(id);
        String sessionId = current.query(String.class).single();
        tokens.execute(session.getRefreshToken());

        mvc.perform(post("/account/logouts")
                        .with(fromGateway())
                        .contentType("application/json")
                        .content("""
                                {"accessToken":"%s"}
                                """.formatted(session.getAccessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("ENDED"));

        assertThat(current.query(String.class).optional()).isEmpty();
        assertThat(jdbc.sql(
                                "SELECT payload->>'sessionId' FROM outbox_event WHERE event_type='EV-ACC-02' AND message_key=?")
                        .param(id)
                        .query(String.class)
                        .list())
                .containsExactly(sessionId);
    }

    enum NonCurrentLogout {
        EXPIRED_SESSION,
        UNVERIFIABLE_ACCESS,
        REPLACED_REFRESH
    }

    @ParameterizedTest
    @EnumSource(NonCurrentLogout.class)
    @DisplayName("F-ACC-05 로그아웃 A2·E1 자연 만료·자격 검증 불가·교체 전 토큰에는 세션 변경과 종료 통지 없이 NOT_CURRENT로 답한다")
    void logoutWithoutCurrentCredential(NonCurrentLogout scenario, @Autowired MockMvc mvc) throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var session = Objects.requireNonNull(login.execute(new LoginCitizen.Command("demo001", password, false))
                .session());
        String refresh = session.getRefreshToken();
        String body = switch (scenario) {
            case EXPIRED_SESSION -> {
                assertThat(jdbc.sql("""
                        UPDATE login_session SET login_at=now()-interval '25 hours',
                            absolute_expires_at=now()-interval '1 hour' WHERE account_id=?
                        """).param(id).update()).isOne();
                yield """
                        {"refreshToken":"%s"}
                        """.formatted(refresh);
            }
            case UNVERIFIABLE_ACCESS -> """
                    {"accessToken":"invalid-access-token"}
                    """;
            case REPLACED_REFRESH -> {
                tokens.execute(refresh);
                yield """
                        {"refreshToken":"%s"}
                        """.formatted(refresh);
            }
        };
        var current = jdbc.sql("SELECT * FROM login_session WHERE account_id=?").param(id);
        var before = current.query().singleRow();

        mvc.perform(post("/account/logouts")
                        .with(fromGateway())
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("NOT_CURRENT"))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist())
                .andExpect(jsonPath("$.data.refreshToken").doesNotExist());

        assertThat(current.query().singleRow()).isEqualTo(before);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-02' AND message_key=?")
                        .param(id)
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    enum LogoutFailure {
        REDIS,
        AUDIT_WRITE
    }

    @ParameterizedTest
    @EnumSource(LogoutFailure.class)
    @DisplayName("F-ACC-05 로그아웃 E1 종료 실패 시 세션을 유지하고 같은 토큰으로 재시도하면 한 번만 종료한다")
    void retryLogoutAfterFailure(LogoutFailure failure, @Autowired MockMvc mvc) throws Exception {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var session = Objects.requireNonNull(login.execute(new LoginCitizen.Command("demo001", password, false))
                .session());
        var current = jdbc.sql("SELECT session_id FROM login_session WHERE account_id=?")
                .param(id);
        String sessionId = current.query(String.class).single();
        var events = jdbc.sql(
                        "SELECT payload->>'sessionId' FROM outbox_event WHERE event_type='EV-ACC-02' AND message_key=?")
                .param(id);
        var request = post("/account/logouts")
                .with(fromGateway())
                .contentType("application/json")
                .content("""
                        {"accessToken":"%s"}
                        """.formatted(session.getAccessToken()));
        if (failure == LogoutFailure.REDIS) {
            doThrow(new RedisConnectionFailureException("unavailable"))
                    .doCallRealMethod()
                    .when(replica)
                    .prepare(eq(id), anyLong());
        } else {
            doThrow(new org.springframework.dao.DataAccessResourceFailureException("unavailable"))
                    .doCallRealMethod()
                    .when(audit)
                    .changed(eq("LOGOUT"), eq(id), eq("CITIZEN"), eq(id), isNull(), any());
        }

        mvc.perform(request)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
        assertThat(current.query(String.class).single()).isEqualTo(sessionId);
        assertThat(events.query(String.class).list()).isEmpty();

        mvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("ENDED"));
        assertThat(current.query(String.class).optional()).isEmpty();
        mvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("NOT_CURRENT"));
        assertThat(events.query(String.class).list()).containsExactly(sessionId);
    }

    @Test
    @DisplayName("F-ACC-05 로그아웃 A2 Redis 준비 중 새 로그인이 확정되면 새 세션은 끝내지 않는다")
    void loginDuringLogout() {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var command = new LoginCitizen.Command("demo001", password, false);
        var original = Objects.requireNonNull(login.execute(command).session());
        var replacement = new java.util.concurrent.atomic.AtomicReference<String>();
        doAnswer(call -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    var applied = call.callRealMethod();
                    replacement.set(
                            Objects.requireNonNull(login.execute(command).session())
                                    .getAccessToken());
                    return applied;
                })
                .doCallRealMethod()
                .when(replica)
                .prepare(eq(id), anyLong());

        assertThat(logout.execute(new LogoutSession.Logout(original.getAccessToken(), null)))
                .isEqualTo("NOT_CURRENT");
        assertThat(jdbc.sql(
                                "SELECT payload->>'reason' FROM outbox_event WHERE event_type='EV-ACC-02' AND message_key=?")
                        .param(id)
                        .query(String.class)
                        .list())
                .containsExactly("NEW_LOGIN");
        assertThat(logout.execute(new LogoutSession.Logout(replacement.get(), null)))
                .isEqualTo("ENDED");
    }

    @Test
    @DisplayName("F-ACC-07 비밀번호 변경은 일반 세션을 유지하고 이전 비밀번호로는 로그인할 수 없다")
    void changeCitizenPassword() {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        var command = new LoginCitizen.Command("demo001", password, false);
        var original = Objects.requireNonNull(login.execute(command).session());
        var user = jdbc.sql("SELECT session_id,session_version FROM login_session WHERE account_id=?")
                .param(id)
                .query((r, n) ->
                        new CurrentUser(id, UserRole.CITIZEN, null, r.getString(1), r.getLong(2), "NORMAL", null, null))
                .single();
        var next = "Next!2x" + UUID.randomUUID();
        var changed = changePassword.execute(user, new ChangePassword.Command(password, next));
        assertThat(changed.result()).isEqualTo("CHANGED");
        assertThat(changed.session()).isNull();
        assertThatThrownBy(() -> login.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_LOGIN_FAILED));
        assertThat(logout.execute(new LogoutSession.Logout(original.getAccessToken(), null)))
                .isEqualTo("ENDED");
        assertThat(login.execute(new LoginCitizen.Command("demo001", next, false))
                        .result())
                .isEqualTo("LOGGED_IN");
    }

    @Autowired
    com.moduta.account.infra.event.consume.TenantChangeHandler tenantChanges;

    @Autowired
    org.springframework.data.redis.core.StringRedisTemplate sessionRedis;

    // F-ACC-23 최초 변경으로 받은 로그인과 토큰 버전은 준비 전환 뒤에도 그대로다.
    private void verifySameMasterSession(String accountId) {
        var key = "account:session:" + accountId;
        assertThat(jdbc.sql("""
                SELECT count(*) FROM tenant_followup f JOIN outbox_event o ON o.tenant_id=f.tenant_id
                WHERE o.event_type='EV-ACC-07' AND o.event_id::text=f.pending_work->>'eventId'
                AND o.payload->>'accountId'=f.pending_work->>'masterAccountId'
                """).query(Integer.class).single()).isOne();
        var before = json.readTree(sessionRedis.opsForValue().get(key));
        assertThat(before.path("sessionType").asString()).isEqualTo("READY_CHECK_PENDING");
        var at = java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC);
        var payload = json.createObjectNode()
                .put("tenantId", "001")
                .put("changeType", "APPLY")
                .put("changeNo", 2)
                .put("appliedNo", 2)
                .put("previousAppliedNo", 1)
                .put("operationStatus", "READY")
                .put("appliedAt", at.toString());
        payload.putObject("flags").put("isAccountManageAllowed", true);
        tenantChanges.handle(
                new com.moduta.common.event.EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, at, "001", payload));
        var after = json.readTree(sessionRedis.opsForValue().get(key));
        assertThat(after.path("sessionType").asString()).isEqualTo("NORMAL");
        assertThat(after.path("sessionId")).isEqualTo(before.path("sessionId"));
        assertThat(after.path("sessionVersion")).isEqualTo(before.path("sessionVersion"));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-07 비밀번호 변경 A1·E4 최초 변경 뒤 새 세션 발급 실패 시 변경을 유지하고 재로그인을 안내한다")
    void firstMasterPasswordChange(boolean failIssue, @Autowired IssueTenantMaster issue, @Autowired LoginAdmin admin) {
        centralMaster();
        var master = issue.execute(new IssueTenantMaster.Command("001", "담당자", "central"));
        var temporary = Objects.requireNonNull(master.temporaryPassword());
        var original = admin.execute(LoginAdminCommand.builder()
                .loginId(master.loginId())
                .password(temporary)
                .build());
        var user = jdbc.sql("SELECT session_id,session_version FROM login_session WHERE account_id=?")
                .param(master.accountId())
                .query((r, n) -> new CurrentUser(
                        master.accountId(),
                        UserRole.TENANT_MASTER,
                        new TenantId("001"),
                        r.getString(1),
                        r.getLong(2),
                        original.getSessionType(),
                        null,
                        null))
                .single();
        doAnswer(call -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return call.callRealMethod();
                })
                .when(replica)
                .prepare(eq(master.accountId()), anyLong());
        if (failIssue) {
            doCallRealMethod()
                    .doThrow(new org.springframework.transaction.CannotCreateTransactionException("unavailable"))
                    .doCallRealMethod()
                    .when(transactions)
                    .getTransaction(any());
        }
        var next = "Next!2x" + UUID.randomUUID();
        var result = changePassword.execute(user, new ChangePassword.Command(temporary, next));
        if (failIssue) {
            assertThat(result.result()).isEqualTo("CHANGED_LOGIN_REQUIRED");
            assertThat(result.session()).isNull();
            var pending = admin.execute(LoginAdminCommand.builder()
                    .loginId(master.loginId())
                    .password(next)
                    .build());
            assertThat(pending.getSessionType()).isEqualTo("READY_CHECK_PENDING");
            var refreshed = json.valueToTree(tokens.execute(pending.getRefreshToken()));
            assertThat(refreshed.path("sessionType").asString()).isEqualTo("READY_CHECK_PENDING");
            assertThat(logout.execute(new LogoutSession.Logout(
                            refreshed.path("accessToken").asString(), null)))
                    .isEqualTo("ENDED");
        } else {
            assertThat(result.result()).isEqualTo("CHANGED");
            assertThat(Objects.requireNonNull(result.session()).getSessionType())
                    .isEqualTo("READY_CHECK_PENDING");
            verifySameMasterSession(master.accountId());
            assertThat(logout.execute(new LogoutSession.Logout(
                            Objects.requireNonNull(result.session()).getAccessToken(), null)))
                    .isEqualTo("ENDED");
        }
        assertThat(logout.execute(new LogoutSession.Logout(original.getAccessToken(), null)))
                .isEqualTo("NOT_CURRENT");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-07' AND message_key='001'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-01 전화번호 불일치 다섯 번이면 인증 요청을 폐기하고 진짜 번호로도 쓸 수 없다")
    void mismatch() {
        var challenge = start.execute(PHONE);
        for (int i = 0; i < 5; i++)
            assertThat(phone.execute("01000000002", challenge.verificationId()).result())
                    .isEqualTo("CODE_UNUSABLE");
        assertThat(phone.execute(PHONE, challenge.verificationId()).result()).isEqualTo("CODE_UNUSABLE");
        verifyNoInteractions(octomo);
        assertThat(jdbc.sql(
                                "SELECT message_cipher IS NULL AND invalidated_at IS NOT NULL AND attempt_count=5 FROM phone_challenge")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @MockitoSpyBean
    com.moduta.account.domain.PersonalData data;

    private void rejectSignup(SignupCitizen.Command command, com.moduta.account.domain.AccountError expected) {
        assertThatThrownBy(() -> signup.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private SignupCitizen.Command anotherName(SignupCitizen.Command request, String name) {
        return new SignupCitizen.Command(
                request.signupProof(), PHONE, "demo002", password, name, request.birthDate(), request.consent());
    }

    @Test
    @DisplayName("F-ACC-01 A5·A6 이름과 무관하게 중복 가입을 거절하고 원래 번호와 세션을 유지한다")
    void existingMemberKeepsPhoneAndSession() {
        var member = signup.execute(request());
        var active = Objects.requireNonNull(login.execute(new LoginCitizen.Command("demo001", password, false))
                .session());
        var id = Objects.requireNonNull(member.userId());
        var oldVersion = jdbc.sql("SELECT credential_version FROM account WHERE account_id=?")
                .param(id)
                .query(Long.class)
                .single();
        var otherDate = anotherProof(id);
        rejectSignup(
                new SignupCitizen.Command(
                        otherDate.signupProof(), PHONE, "demo002", password, "테스트", "2000-02-28", otherDate.consent()),
                ACC_PHONE_UNAVAILABLE);
        var same = anotherProof(id);
        availability.execute(PHONE);
        rejectSignup(same, ACC_PHONE_UNAVAILABLE);
        rejectSignup(anotherName(same, "다른사람"), ACC_SIGNUP_PROOF_INVALID);
        rejectSignup(anotherName(anotherProof(id), "다른사람"), ACC_PHONE_UNAVAILABLE);
        verify(policy).record(any());
        assertThat(jdbc.sql("SELECT count(*) FROM account WHERE role_code='CITIZEN'")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql(
                                "SELECT credential_version FROM account JOIN citizen_profile USING(account_id) WHERE account_id=? AND status='ACTIVE' AND phone_key=? AND phone_detached_at IS NULL")
                        .params(id, data.digest("phone", 1, PHONE))
                        .query(Long.class)
                        .single())
                .isEqualTo(oldVersion);
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-02','EV-ACC-11','EV-ACC-13')")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(logout.execute(new LogoutSession.Logout(active.getAccessToken(), null)))
                .isEqualTo("ENDED");
    }

    private SignupCitizen.Command anotherProof(String id) {
        var proof = UUID.randomUUID().toString();
        var flow = UUID.randomUUID().toString();
        jdbc.sql(
                        "INSERT INTO signup_proof(proof_hash,proof_type,status,subject_key,flow_id,expires_at) SELECT ?,'PHONE','ISSUED',phone_key,?,now()+interval '30 minutes' FROM citizen_profile WHERE account_id=?")
                .params(com.moduta.account.domain.AccountInputs.digest(proof), flow, id)
                .update();
        var consent = new SignupCitizen.Consent(
                "PHONE",
                flow,
                "new-presentation",
                List.of(new PolicyClient.Choice("version", "TERMS_OF_SERVICE", true)));
        return new SignupCitizen.Command(proof, PHONE, "demo002", password, "테 스 트", BIRTH_DATE, consent);
    }

    @Test
    @DisplayName("F-ACC-01 A1 10분 넘은 가입 처리 중 신청만 정리하고 새 가입을 허용한다")
    void onlyExpiredPendingApplicationCanBeReplaced() {
        doThrow(RemoteCallException.noResponse("policy", new java.io.IOException()))
                .doAnswer(i -> {
                    PolicyClient.Request req = i.getArgument(0);
                    return ApiResponse.of(new PolicyClient.Recorded(
                            req.signupRequestId(), req.accountId(), "RECORDED", Instant.now()));
                })
                .when(policy)
                .record(any());
        var original = request();
        assertThat(signup.execute(original).result()).isEqualTo("PENDING");
        var id = jdbc.sql("SELECT account_id FROM account WHERE status='JOINING'")
                .query(String.class)
                .single();
        var next = anotherProof(id);
        rejectSignup(next, ACC_SIGNUP_IN_PROGRESS);
        jdbc.sql("UPDATE account SET created_at=now()-interval '11 minutes' WHERE account_id=?")
                .param(id)
                .update();
        assertThat(signup.execute(next).result()).isEqualTo("COMPLETED");
        rejectSignup(original, ACC_SIGNUP_PROOF_INVALID);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-01'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @MockitoSpyBean
    PasswordVerifier verifier;

    @MockitoSpyBean
    PlatformTransactionManager transactions;

    @Autowired
    ChangePassword changePassword;

    @Test
    @DisplayName("F-ACC-01 A4 이관 등록이 번호 조회 직후 먼저 커밋되면 임시 계정은 남기지 않고 가입 증표를 무효화한다")
    void migrationWinsDuringSignup() {
        var attempt = request();
        var migration = new TransactionTemplate(transactions);
        migration.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // 번호 점유 조회가 끝나고 가입 프로필을 넣기 전에 별도 트랜잭션에서 이관을 확정한다.
        doAnswer(invocation -> {
                    migration.executeWithoutResult(s -> firstLoginProfile("migrated"));
                    return invocation.callRealMethod();
                })
                .when(verifier)
                .hash(password);

        rejectSignup(attempt, ACC_PHONE_UNAVAILABLE);
        assertThat(jdbc.sql("SELECT status FROM signup_proof WHERE proof_type='PHONE'")
                        .query(String.class)
                        .single())
                .isEqualTo("INVALID");
        rejectSignup(attempt, ACC_SIGNUP_PROOF_INVALID);
        assertThat(jdbc.sql("SELECT account_id FROM account WHERE role_code='CITIZEN'")
                        .query(String.class)
                        .list())
                .containsExactly("migrated");
        assertThat(jdbc.sql("SELECT phone_key FROM citizen_profile WHERE account_id='migrated'")
                        .query(String.class)
                        .single())
                .isEqualTo(data.digest("phone", 1, PHONE));
        verifyNoInteractions(policy);
    }

    @Test
    @DisplayName("F-ACC-07 E5 비밀번호 검증 도중 탈퇴가 접수되면 자격과 재설정 요청을 유지한다")
    void withdrawalDuringPasswordCheck() {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        login.execute(new LoginCitizen.Command("demo001", password, false));
        var user = jdbc.sql("SELECT session_id,session_version FROM login_session WHERE account_id=?")
                .param(id)
                .query((r, n) ->
                        new CurrentUser(id, UserRole.CITIZEN, null, r.getString(1), r.getLong(2), "NORMAL", null, null))
                .single();
        var credentials = jdbc.sql("SELECT password_hash,credential_version FROM account WHERE account_id=?")
                .param(id);
        var before = credentials.query().singleRow();
        jdbc.sql("""
                INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,account_id,
                    credential_version,binding_hash,expires_at,verified_at)
                SELECT 'reset',p.phone_key,p.phone_key_version,'RESET',a.account_id,a.credential_version,
                    repeat('b',64),now()+interval '5 minutes',now()
                FROM account a JOIN citizen_profile p USING(account_id) WHERE a.account_id=?
                """).param(id).update();
        doAnswer(invocation -> {
                    var valid = invocation.callRealMethod();
                    jdbc.sql("UPDATE account SET status='WITHDRAWING',state_version=state_version+1 WHERE account_id=?")
                            .param(id)
                            .update();
                    return valid;
                })
                .when(verifier)
                .matches(eq(password), anyString());

        var change = new ChangePassword.Command(password, "Next!2x" + UUID.randomUUID());
        assertThatThrownBy(() -> changePassword.execute(user, change))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_CREDENTIAL_CHANGED));
        assertThat(credentials.query().singleRow()).isEqualTo(before);
        assertThat(jdbc.sql("SELECT invalidated_at IS NULL FROM phone_challenge WHERE challenge_id='reset'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    private void firstLoginProfile(String id) {
        jdbc.sql("INSERT INTO account(account_id,role_code,status) VALUES (?,'CITIZEN','FIRST_LOGIN')")
                .param(id)
                .update();
        jdbc.sql(
                        "INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,identity_key,identity_key_version,identity_key_source) VALUES (?,'CITIZEN',?,1,?,?,1,'PHONE_NAME')")
                .params(
                        id,
                        data.digest("phone", 1, PHONE),
                        data.seal("citizen_profile", id, "phone_cipher", PHONE),
                        data.digest("identity", 1, "PHONE_NAME", PHONE, "테스트"))
                .update();
    }

    @Test
    @DisplayName("F-ACC-01 A4·A7 이관 번호는 이름과 무관하게 같은 응답으로 거절하고 증표를 한 번만 소비한다")
    void protectMigratedNumber() {
        var attempt = request();
        firstLoginProfile("migrated");
        availability.execute(PHONE);
        rejectSignup(anotherName(attempt, "다른사람"), ACC_PHONE_UNAVAILABLE);
        jdbc.sql("UPDATE citizen_profile SET verified_at=now() WHERE account_id='migrated'")
                .update();
        rejectSignup(anotherName(attempt, "테 스 트"), ACC_SIGNUP_PROOF_INVALID);
        var same = anotherProof("migrated");
        rejectSignup(same, ACC_PHONE_UNAVAILABLE);
        rejectSignup(anotherName(same, "다른사람"), ACC_SIGNUP_PROOF_INVALID);
        assertThat(jdbc.sql("SELECT count(*) FROM signup_proof WHERE status='INVALID'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        verifyNoInteractions(policy);
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM account JOIN citizen_profile USING(account_id) WHERE account_id='migrated' AND status='FIRST_LOGIN' AND phone_key=? AND identity_key=? AND phone_detached_at IS NULL")
                        .params(data.digest("phone", 1, PHONE), data.digest("identity", 1, "PHONE_NAME", PHONE, "테스트"))
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-02','EV-ACC-11','EV-ACC-13')")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-01·29 첫 로그인 전 번호도 DB 고유 제약으로 중복을 막는다")
    void uniqueEvenBeforeVerification() {
        firstLoginProfile("first");
        assertThatThrownBy(() -> firstLoginProfile("other"))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class)
                .hasMessageContaining("uq_citizen_profile_phone");
    }

    @Test
    @DisplayName("F-ACC-03 A2 과거에 번호가 분리된 계정은 로그인 시 새 번호 확인을 요구한다")
    void existingDetachedAccount() {
        var member = signup.execute(request());
        jdbc.sql(
                        "UPDATE citizen_profile SET phone_key=NULL,phone_key_version=NULL,phone_cipher=NULL,verified_at=NULL,identity_key=NULL,identity_key_version=NULL,identity_key_source=NULL,birth_date_key=NULL,birth_date_key_version=NULL,phone_detached_at=now() WHERE account_id=?")
                .param(Objects.requireNonNull(member.userId()))
                .update();
        var result = login.execute(new LoginCitizen.Command("demo001", password, false));
        assertThat(result.result()).isEqualTo("PHONE_REQUIRED");
        assertThat(result.session()).isNull();
        assertThat(result.rephoneProof()).isNotBlank();
    }
}
