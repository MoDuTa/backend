package com.moduta.account.application.profile;

import static com.moduta.account.application.profile.ApplyNoticeApproval.*;
import static org.assertj.core.api.Assertions.*;

import com.moduta.account.application.signup.AcceptGuidance;
import com.moduta.account.config.MigrationAgencies;
import com.moduta.account.domain.PersonalData;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.idempotency.RequestActor;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;

/** F-ACC-08 시민 내 정보 조회 · F-ACC-23 지자체 상태 변경 반영 P1. */
@IntegrationTest
@SpringBootTest
@Sql("/sql/migration/registrations.sql")
class NoticeApprovalIntegrationTest {
    private static final Scope FIRST = new Scope("001", "batch", "ORG", 3);
    private static final Scope SECOND = new Scope("002", "batch", "ORG", 3);

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplyNoticeApproval changes;

    @Autowired
    AcceptGuidance lists;

    @Autowired
    DatabaseTime time;

    @Autowired
    ReadCitizenProfile profile;

    @Autowired
    PersonalData data;

    @Autowired
    MigrationAgencies agencies;

    Instant now;

    @DynamicPropertySource
    static void cipher(DynamicPropertyRegistry registry) {
        var key = new byte[32];
        new SecureRandom().nextBytes(key);
        registry.add(
                "moduta.account.protection.cipher.keys.1",
                () -> Base64.getEncoder().encodeToString(key));
    }

    private void prepare() {
        activate();
        endAndVerify();
    }

    private void activate() {
        now = time.now();
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '1 year'")
                .update();
        jdbc.sql("""
            UPDATE account SET status='ACTIVE',login_id='moved1',password_hash='$argon2id$v=19$fixture',
               joined_at=now()-interval '1 day' WHERE account_id='pending'
            """).update();
        jdbc.sql("UPDATE citizen_profile SET phone_cipher=?,name_cipher=? WHERE account_id='pending'")
                .params(
                        data.seal("citizen_profile", "pending", "phone_cipher", "01000000001"),
                        data.seal("citizen_profile", "pending", "name_cipher", "이나루"))
                .update();
    }

    private void endAndVerify() {
        jdbc.sql("UPDATE tenant_followup SET applied_no=3,latest_no=4,ended_at=now()")
                .update();
        assertThat(submit("001", 1, "one", "001").isVerified()).isTrue();
        assertThat(submit("002", 1, "two", "002").isVerified()).isTrue();
    }

    private AcceptGuidance.Result submit(String tenant, long version, String key, String... ids) {
        var caller = new RequestActor(RequestActor.Type.SERVICE, tenant + ".integration");
        return lists.execute(
                IdempotencyKey.of(key, caller, new TenantId(tenant), Map.of()),
                new AcceptGuidance.Command(3, "ORG", "batch", version, Integer.toString(ids.length), List.of(ids)));
    }

    private Approval approval(String id, long version) {
        return new Approval(
                version,
                List.of(id),
                "org-ref",
                "privacy-ref",
                now.minusSeconds(60),
                now.plusSeconds(3600),
                "기관" + id,
                "서비스",
                "운영 종료",
                "공식 문의처");
    }

    private Receipt confirm(Scope scope, long seq, Receipt receipt) {
        return changes.execute(scope, seq, new Confirmation(receipt.hash(), now.plusSeconds(7200)));
    }

    private void approve(Scope scope, long seq, long version) {
        var receipt = changes.execute(scope, seq, approval(scope.tenantId(), version));
        assertThat(receipt.status()).isEqualTo(Status.APPLIED);
        assertThat(confirm(scope, seq, receipt).status()).isEqualTo(Status.CONFIRMED);
    }

    private List<String> names() {
        return new ApprovedMigrationNotices(jdbc)
                .forCitizen("pending").stream()
                        .map(ReadCitizenProfile.Notice::orgName)
                        .toList();
    }

    @Test
    @DisplayName("API-ACC-21 두 승인 근거와 최신 대조를 마친 본인만 내부 시험에서 조회하고 운영 기본값은 빈 배열이다")
    void explicitPublicationOnly() {
        prepare();
        var receipt = changes.execute(FIRST, 1, approval("001", 1));
        assertThat(names()).isEmpty();
        assertThat(confirm(FIRST, 1, receipt).status()).isEqualTo(Status.CONFIRMED);
        assertThat(new ApprovedMigrationNotices(jdbc).forCitizen("another")).isEmpty();
        var simulation = new ReadCitizenProfile(jdbc, data, agencies, Optional.of(new ApprovedMigrationNotices(jdbc)));
        assertThat(simulation.execute("pending").migrationNotices())
                .singleElement()
                .satisfies(n -> {
                    assertThat(n.orgName()).isEqualTo("기관001");
                    assertThat(n.expiresAt().toInstant()).isEqualTo(now.plusSeconds(3600));
                });
        assertThat(profile.execute("pending").migrationNotices()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-23 기관·개인정보 확인 중 하나가 빠지거나 명단·요청·실제 종료 번호가 다르면 이전 안내도 숨긴다")
    void invalidEvidence() {
        prepare();
        int seq = 0;
        for (var a : List.of(
                new Approval(1, List.of("001"), "", "p", now, now.plusSeconds(60), "기관", "서비스", "사유", "문의"),
                new Approval(1, List.of("001"), "o", "", now, now.plusSeconds(60), "기관", "서비스", "사유", "문의"),
                approval("002", 1),
                approval("001", 2),
                new Approval(
                        1, List.of("001", "missing"), "o", "p", now, now.plusSeconds(60), "기관", "서비스", "사유", "문의"))) {
            approve(FIRST, ++seq, 1);
            assertThat(names()).containsExactly("기관001");
            assertThat(changes.execute(FIRST, ++seq, a).status()).isEqualTo(Status.BLOCKED);
            assertThat(names()).isEmpty();
        }
        approve(FIRST, ++seq, 1);
        assertThat(changes.execute(new Scope("001", "batch", "OTHER", 3), ++seq, approval("001", 1))
                        .status())
                .isEqualTo(Status.UNKNOWN_SCOPE);
        assertThat(changes.execute(new Scope("001", "batch", "ORG", 4), seq, approval("001", 1))
                        .status())
                .isEqualTo(Status.BLOCKED);
        assertThat(names()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-23 순번 누락 중 이전 승인과 늦은 확인은 복원하지 않고 새 승인과 최신 대조를 요구한다")
    void gap() {
        prepare();
        approve(FIRST, 1, 1);
        var gap = changes.execute(FIRST, 3, new Revocation());
        assertThat(gap).isEqualTo(new Receipt(Status.BLOCKED, 1, 3, null));
        assertThat(names()).isEmpty();
        assertThat(changes.execute(FIRST, 2, approval("001", 1)).status()).isEqualTo(Status.BLOCKED);
        assertThat(changes.execute(FIRST, 3, new Revocation()).status()).isEqualTo(Status.BLOCKED);
        assertThat(names()).isEmpty();
        approve(FIRST, 4, 1);
        assertThat(names()).containsExactly("기관001");
        assertThat(changes.execute(FIRST, 4, new Confirmation(null, null)).status())
                .isEqualTo(Status.BLOCKED);
        assertThat(names()).isEmpty();
        assertThat(changes.execute(FIRST, 4, approval("001", 1)).status()).isEqualTo(Status.BLOCKED);
    }

    @Test
    @DisplayName("F-ACC-23 순번 대조값 불일치·같은 순번 충돌·구판 재전송 때 다른 지역은 유지한다")
    void conflict() {
        prepare();
        approve(SECOND, 1, 1);
        approve(FIRST, 1, 1);
        assertThat(names()).containsExactlyInAnyOrder("기관001", "기관002");
        assertThat(changes.execute(FIRST, 1, new Confirmation("wrong", now.plusSeconds(60)))
                        .status())
                .isEqualTo(Status.BLOCKED);
        assertThat(names()).containsExactly("기관002");
        approve(FIRST, 2, 1);
        assertThat(changes.execute(FIRST, 2, new Revocation()).status()).isEqualTo(Status.BLOCKED);
        assertThat(names()).containsExactly("기관002");
        approve(FIRST, 3, 1);
        assertThat(changes.execute(FIRST, 1, approval("001", 1)).status()).isEqualTo(Status.BLOCKED);
        assertThat(names()).containsExactly("기관002");
    }

    @Test
    @DisplayName("F-ACC-08 등록 뒤 보류 건은 명단 검증과 승인 대조 뒤에도 제외한다")
    void held() {
        jdbc.sql("UPDATE migration_match SET identity_key=repeat('f',64) WHERE tenant_id='001'")
                .update();
        jdbc.sql("UPDATE migration_request SET hold_reason='NAME_MISMATCH',held_at=now() WHERE tenant_id='001'")
                .update();
        prepare();
        approve(FIRST, 1, 1);
        assertThat(names()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-08 D-ACC-84 정정으로 보류를 해제한 원 요청은 최신 검사로 대조하고 함께 승인해도 한 건이다")
    void corrected() {
        jdbc.sql("UPDATE migration_match SET identity_key=repeat('f',64) WHERE tenant_id='001'")
                .update();
        jdbc.sql("UPDATE migration_request SET hold_reason='NAME_MISMATCH',held_at=now() WHERE tenant_id='001'")
                .update();
        activate();
        jdbc.sql("""
            INSERT INTO migration_check(check_id,tenant_id,legacy_org_id,service_name,closure_ref,status,snapshot_version)
            VALUES ('fixed','001','ORG','legacy','ref','DONE','2')
            """).update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,identity_key,
                identity_key_version,result,input_hash)
            VALUES ('fixed','001','001',repeat('a',64),1,repeat('b',64),1,'CLEAR',repeat('e',64))
            """).update();
        jdbc.sql("""
            INSERT INTO migration_request(tenant_id,migration_id,request_id,source_id,check_id,input_hash,
                previous_request_id,original_request_id,account_id,first_result,final_result,status)
            VALUES ('001','batch','corrected','001','fixed',repeat('e',64),'001','001','pending','CREATED','CREATED','REGISTERED')
            """).update();
        jdbc.sql("UPDATE migration_request SET hold_reason=NULL,held_at=NULL WHERE request_id='001'")
                .update();
        endAndVerify();
        approve(FIRST, 1, 1);
        assertThat(names()).containsExactly("기관001");
        assertThat(submit("001", 2, "both", "001", "corrected").isVerified()).isTrue();
        var both = new Approval(
                2, List.of("001", "corrected"), "o", "p", now, now.plusSeconds(3600), "기관", "서비스", "사유", "문의");
        confirm(FIRST, 2, changes.execute(FIRST, 2, both));
        assertThat(names()).containsExactly("기관");
    }

    @Test
    @DisplayName("F-ACC-08 명단에 남아도 현재 본인 대조 실패와 실제 종료 번호 변경은 즉시 반영한다")
    void identity() {
        prepare();
        approve(FIRST, 1, 1);
        approve(SECOND, 1, 1);
        jdbc.sql("UPDATE migration_match SET identity_key_version=2 WHERE tenant_id='001'")
                .update();
        assertThat(names()).containsExactly("기관002");
        jdbc.sql("UPDATE tenant_followup SET applied_no=4 WHERE tenant_id='002'")
                .update();
        assertThat(names()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-08 회원 보관 기한이 더 이르면 그 시각을 반환하고 만료 정각부터 숨긴다")
    void retention() {
        prepare();
        approve(FIRST, 1, 1);
        jdbc.sql("""
            DO $$
            BEGIN
              UPDATE tenant_followup SET service_opened_at=statement_timestamp()-interval '3 years'+interval '1 second'
              WHERE tenant_id='001';
              IF (SELECT expires_at FROM approved_migration_notice) IS DISTINCT FROM statement_timestamp()+interval '1 second'
              THEN RAISE EXCEPTION 'earlier deadline missing'; END IF;
              UPDATE tenant_followup SET service_opened_at=statement_timestamp()-interval '3 years' WHERE tenant_id='001';
              IF EXISTS(SELECT FROM approved_migration_notice) THEN RAISE EXCEPTION 'expired notice'; END IF;
            END $$;
            """).update();
    }

    @Test
    @DisplayName("F-ACC-23 철회 후 같은 철회 재시도와 과거 승인 대조로 개인 안내를 복원하지 않는다")
    void revoked() {
        prepare();
        var receipt = changes.execute(FIRST, 1, approval("001", 1));
        confirm(FIRST, 1, receipt);
        assertThat(names()).containsExactly("기관001");
        assertThat(changes.execute(FIRST, 2, new Revocation()).status()).isEqualTo(Status.APPLIED);
        assertThat(changes.execute(FIRST, 2, new Revocation()).status()).isEqualTo(Status.REPLAY);
        assertThat(confirm(FIRST, 1, receipt).status()).isEqualTo(Status.BLOCKED);
        assertThat(names()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-23 같은 승인 두 번과 철회·승인 재시도가 경합해도 한 건만 반영하고 철회 뒤 되살리지 않는다")
    void race() {
        prepare();
        var a = approval("001", 1);
        var results = ConcurrentCalls.twice(() -> changes.execute(FIRST, 1, a));
        assertThat(results).allSatisfy(r -> assertThat(r.error()).isNull());
        assertThat(results)
                .extracting(r -> r.value().status())
                .containsExactlyInAnyOrder(Status.APPLIED, Status.REPLAY);
        confirm(FIRST, 1, results.getFirst().value());
        assertThat(names()).containsExactly("기관001");
        assertThat(ConcurrentCalls.together(
                        () -> changes.execute(FIRST, 2, new Revocation()), () -> changes.execute(FIRST, 1, a)))
                .allSatisfy(r -> assertThat(r.error()).isNull());
        assertThat(names()).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM migration_guidance")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(changes.execute(FIRST, 1, a).status()).isEqualTo(Status.BLOCKED);
        assertThat(names()).isEmpty();
    }

    @Test
    @DisplayName("API-ACC-78 구판의 409를 재생할 때도 새 명단은 유지하고 개인 안내만 차단한다")
    void replayRejectedList() {
        prepare();
        assertThatThrownBy(() -> submit("001", 1, "conflict"))
                .isInstanceOf(com.moduta.common.core.error.BusinessException.class);
        assertThat(submit("001", 2, "new", "001").isVerified()).isTrue();
        approve(FIRST, 1, 2);
        assertThat(names()).containsExactly("기관001");
        assertThatThrownBy(() -> submit("001", 1, "conflict"))
                .isInstanceOf(com.moduta.common.core.error.BusinessException.class);
        assertThat(names()).isEmpty();
        assertThat(jdbc.sql("SELECT list_version FROM migration_scope WHERE tenant_id='001' AND list_status='VERIFIED'")
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);
    }

    @Test
    @DisplayName("API-ACC-78 명단 교체·구판 멱등 재전송·대기·누락·충돌은 이전 승인을 재사용하지 않는다")
    void roster() {
        prepare();
        approve(FIRST, 1, 1);
        assertThat(submit("001", 2, "new", "001").isVerified()).isTrue();
        assertThat(names()).isEmpty();
        approve(FIRST, 2, 2);
        assertThat(names()).containsExactly("기관001");
        assertThat(submit("001", 1, "one", "001").isVerified()).isTrue();
        assertThat(names()).isEmpty();
        approve(FIRST, 3, 2);
        assertThat(submit("001", 3, "pending", "001", "unknown").isVerified()).isFalse();
        assertThat(names()).isEmpty();
        assertThat(submit("001", 4, "empty").isVerified()).isTrue();
        assertThat(changes.execute(FIRST, 4, approval("001", 4)).status()).isEqualTo(Status.BLOCKED);
        assertThat(submit("001", 5, "restored", "001").isVerified()).isTrue();
        approve(FIRST, 5, 5);
        assertThatThrownBy(() -> submit("001", 5, "other"))
                .isInstanceOf(com.moduta.common.core.error.BusinessException.class);
        assertThat(names()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-08 승인 시작 전·승인 만료·최신 확인 만료·탈퇴 뒤에는 안내가 남아 있어도 숨긴다")
    void boundaries() {
        prepare();
        var future = new Approval(
                1, List.of("001"), "o", "p", now.plusSeconds(300), now.plusSeconds(600), "기관", "서비스", "사유", "문의");
        confirm(FIRST, 1, changes.execute(FIRST, 1, future));
        assertThat(names()).isEmpty();
        approve(FIRST, 2, 1);
        jdbc.sql("UPDATE migration_guidance SET expires_at=statement_timestamp()")
                .update();
        assertThat(names()).isEmpty();
        approve(FIRST, 3, 1);
        jdbc.sql("UPDATE migration_scope SET notice_checked_until=statement_timestamp() WHERE tenant_id='001'")
                .update();
        assertThat(names()).isEmpty();
        assertThat(confirm(FIRST, 3, changes.execute(FIRST, 3, approval("001", 1)))
                        .status())
                .isEqualTo(Status.BLOCKED);
        approve(FIRST, 4, 1);
        jdbc.sql(
                        "UPDATE account SET status='WITHDRAWN',withdrawn_at=now(),login_id=NULL,password_hash=NULL WHERE account_id='pending'")
                .update();
        assertThat(names()).isEmpty();
    }
}
