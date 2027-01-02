package com.moduta.account;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.domain.PersonalData;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** F-ACC-08 시민 내 정보 조회 · API-ACC-21. */
@IntegrationTest
@SpringBootTest(
        properties = {
            "moduta.account.migration.agencies[0].tenant-id=001",
            "moduta.account.migration.agencies[0].legacy-org-id=ORG",
            "moduta.account.migration.agencies[0].org-name=가람공단",
            "moduta.account.migration.agencies[1].tenant-id=002",
            "moduta.account.migration.agencies[1].legacy-org-id=ORG",
            "moduta.account.migration.agencies[1].org-name=나루공단",
            "moduta.account.migration.agencies[2].tenant-id=001",
            "moduta.account.migration.agencies[2].legacy-org-id=OTHER",
            "moduta.account.migration.agencies[2].org-name=다온공단"
        })
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Sql("/sql/migration/registrations.sql")
class CitizenProfileIntegrationTest {
    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    PersonalData data;

    @DynamicPropertySource
    static void cipher(DynamicPropertyRegistry registry) {
        var key = new byte[32];
        new SecureRandom().nextBytes(key);
        registry.add(
                "moduta.account.protection.cipher.keys.1",
                () -> Base64.getEncoder().encodeToString(key));
    }

    @BeforeEach
    void citizens() {
        jdbc.sql("""
            INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at)
            VALUES ('regular','CITIZEN','ACTIVE','modu2026','$argon2id$v=19$fixture','2026-01-02 10:03:00+09')
            """).update();
        jdbc.sql("""
            INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,verified_at,name_cipher)
            VALUES ('regular','CITIZEN',repeat('e',64),1,?,now(),?)
            """)
                .params(seal("regular", "phone_cipher", "01000000000"), seal("regular", "name_cipher", "김모두"))
                .update();
        jdbc.sql("UPDATE citizen_profile SET phone_cipher=?,name_cipher=? WHERE account_id='pending'")
                .params(seal("pending", "phone_cipher", "01000000001"), seal("pending", "name_cipher", "이나루"))
                .update();
    }

    private byte[] seal(String id, String column, String value) {
        return data.seal("citizen_profile", id, column, value);
    }

    private ResultActions profile(String user) throws Exception {
        return mvc.perform(get("/me/account")
                .param("userId", user.equals("regular") ? "pending" : "regular")
                .with(fromGateway().user(UserRole.CITIZEN, user)));
    }

    private void activate() {
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '1 year' WHERE service_opened_at IS NULL")
                .update();
        jdbc.sql("UPDATE migration_agency SET retention_until=now()+interval '2 years' WHERE retention_until IS NULL")
                .update();
        jdbc.sql("""
            UPDATE account SET status='ACTIVE',login_id='moved1',password_hash='$argon2id$v=19$fixture',
                   joined_at=clock_timestamp()-interval '1 day' WHERE account_id='pending'
            """).update();
    }

    @Test
    @DisplayName("F-ACC-08 기본 · 일반 시민은 본인 기본 정보와 비밀번호, 미연결 소셜, 빈 이관 목록만 받는다")
    void regular() throws Exception {
        profile("regular")
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.userId").value("regular"))
                .andExpect(jsonPath("$.data.loginId").value("modu2026"))
                .andExpect(jsonPath("$.data.phone").value("01000000000"))
                .andExpect(jsonPath("$.data.name").value("김모두"))
                .andExpect(jsonPath("$.data.joinedAt").value("2026-01-02T10:03:00+09:00"))
                .andExpect(jsonPath("$.data.loginMethods.hasPassword").value(true))
                .andExpect(jsonPath("$.data.loginMethods.isKakaoLinked").value(false))
                .andExpect(jsonPath("$.data.loginMethods.isNaverLinked").value(false))
                .andExpect(jsonPath("$.data.migrationSources").isEmpty())
                .andExpect(jsonPath("$.data.migrationNotices").isEmpty())
                .andExpect(jsonPath("$.data.isMigrationInfoAvailable").value(true))
                .andExpect(jsonPath("$.data.birthDate").doesNotExist())
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
    }

    @Test
    @DisplayName("F-ACC-08 기본 · 타인 번호를 쿼리로 보내도 로그인 수단·이관 지역은 섞이지 않고 정상 전환일을 쓴다")
    void ownerOnly() throws Exception {
        activate();
        jdbc.sql("""
             INSERT INTO social_link(provider,subject_key,account_id)
             VALUES ('KAKAO',repeat('a',64),'regular'), ('NAVER',repeat('b',64),'pending')
             """).update();
        String joined = jdbc.sql("""
             SELECT to_char(joined_at AT TIME ZONE 'Asia/Seoul','YYYY-MM-DD"T"HH24:MI:SS')
             FROM account WHERE account_id='pending'
             """).query(String.class).single();
        profile("pending")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value("pending"))
                .andExpect(jsonPath("$.data.name").value("이나루"))
                .andExpect(jsonPath("$.data.phone").value("01000000001"))
                .andExpect(jsonPath("$.data.joinedAt").value(org.hamcrest.Matchers.startsWith(joined)))
                .andExpect(jsonPath("$.data.loginMethods.isKakaoLinked").value(false))
                .andExpect(jsonPath("$.data.loginMethods.isNaverLinked").value(true))
                .andExpect(jsonPath("$.data.migrationSources.length()").value(2))
                .andExpect(jsonPath("$.data.migrationSources[0].tenantId").value("001"))
                .andExpect(jsonPath("$.data.migrationSources[0].orgName").value("가람공단"))
                .andExpect(jsonPath("$.data.migrationSources[0].serviceName").value("legacy"))
                .andExpect(jsonPath("$.data.migrationSources[0].legacyOrgId").doesNotExist())
                .andExpect(jsonPath("$.data.migrationSources[1].orgName").value("나루공단"));
        profile("regular")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("김모두"))
                .andExpect(jsonPath("$.data.loginMethods.isKakaoLinked").value(true))
                .andExpect(jsonPath("$.data.loginMethods.isNaverLinked").value(false))
                .andExpect(jsonPath("$.data.migrationSources").isEmpty());
    }

    @Test
    @DisplayName("F-ACC-08 E1 · 정상 전환 전 계정과 원본이 없는 회원은 503으로 응답한다")
    void unavailable() throws Exception {
        for (var user : new String[] {"pending", "missing"}) {
            profile(user)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
    }

    @Test
    @DisplayName("F-ACC-08 E1 · 직전 조회 뒤 이름을 복호화하지 못하면 이전 결과 없이 503으로 응답한다")
    void noFallback() throws Exception {
        profile("regular").andExpect(status().isOk());
        jdbc.sql("UPDATE citizen_profile SET name_cipher=phone_cipher WHERE account_id='regular'")
                .update();
        profile("regular")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    @DisplayName("F-ACC-08 D-ACC-84 · 첫 로그인에서 이름이 불일치한 보류 건만 제외한다")
    void held() throws Exception {
        holdFirstRegistration();
        activate();
        profile("pending")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.migrationSources.length()").value(1))
                .andExpect(jsonPath("$.data.migrationSources[0].tenantId").value("002"));
    }

    private void holdFirstRegistration() {
        jdbc.sql("UPDATE migration_match SET identity_key=repeat('f',64) WHERE tenant_id='001'")
                .update();
        jdbc.sql("UPDATE migration_request SET hold_reason='NAME_MISMATCH',held_at=now() WHERE tenant_id='001'")
                .update();
    }

    @Test
    @DisplayName("F-ACC-08 D-ACC-44 · 운영 중지 때는 유지하고 종료 확정 후에는 미승인 안내도 숨긴다")
    void ended() throws Exception {
        activate();
        // Account의 운영 중지 사본은 적용 번호가 올라가고 종료 시각이 비어 있다.
        jdbc.sql("UPDATE tenant_followup SET applied_no=2, latest_no=2 WHERE tenant_id='001'")
                .update();
        profile("pending")
                .andExpect(jsonPath("$.data.migrationSources.length()").value(2));
        endWithNotice();
        assertThat(candidates()).isEmpty();
        profile("pending")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.migrationSources.length()").value(1))
                .andExpect(jsonPath("$.data.migrationSources[0].tenantId").value("002"))
                .andExpect(jsonPath("$.data.migrationNotices").isEmpty())
                .andExpect(jsonPath("$.data.isMigrationInfoAvailable").value(true));
        // 최신 명단의 검증만으로 개인 안내가 승인되지는 않는다.
        assertThat(jdbc.sql("SELECT accept_guidance('001','ORG','batch',3,1,1,ARRAY['001'])")
                        .query(String.class)
                        .single())
                .isEqualTo("VERIFIED");
        assertThat(candidates()).containsExactly("pending");
        profile("pending")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.migrationSources[0].tenantId").value("002"))
                .andExpect(jsonPath("$.data.migrationNotices").isEmpty())
                .andExpect(jsonPath("$.data.isMigrationInfoAvailable").value(true));
        profile("regular").andExpect(jsonPath("$.data.migrationNotices").isEmpty());
    }

    private void endWithNotice() {
        jdbc.sql("UPDATE tenant_followup SET applied_no=3,latest_no=4,ended_at=now() WHERE tenant_id='001'")
                .update();
        jdbc.sql("""
            INSERT INTO migration_guidance(request_id,tenant_id,legacy_org_id,org_name,service_name,ended_at,reason,contact,expires_at)
            SELECT '001',tenant_id,'ORG','가람공단','legacy',ended_at,'운영 종료','가상 문의처',now()+interval '1 month'
            FROM tenant_followup WHERE tenant_id='001'
            """).update();
    }

    private List<String> candidates() {
        return jdbc.sql("SELECT account_id FROM visible_migration_notice")
                .query(String.class)
                .list();
    }

    private String accept(int version, String... ids) {
        return jdbc.sql("SELECT accept_guidance('001','ORG','batch',3,?,?,?)")
                .params(version, ids.length, new SqlArrayValue("text", (Object[]) ids))
                .query(String.class)
                .single();
    }

    @Test
    @DisplayName("F-ACC-23 P1·E4 최신 명단이 대기·충돌하거나 대상이 빠지면 직전 검증 건도 숨긴다")
    void latestListOnly() {
        activate();
        endWithNotice();
        assertThat(accept(1, "001")).isEqualTo("VERIFIED");
        assertThat(candidates()).containsExactly("pending");
        assertThat(accept(2, "001", "missing")).isEqualTo("PENDING");
        assertThat(candidates()).isEmpty();
        assertThat(accept(1, "001")).isEqualTo("STALE");
        assertThat(candidates()).isEmpty();
        assertThat(accept(3, "001")).isEqualTo("VERIFIED");
        assertThat(candidates()).containsExactly("pending");
        assertThat(accept(3)).isEqualTo("CONFLICT");
        assertThat(candidates()).isEmpty();
        assertThat(accept(4, "001")).isEqualTo("VERIFIED");
        assertThat(candidates()).containsExactly("pending");
        assertThat(accept(5)).isEqualTo("VERIFIED");
        assertThat(candidates()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-23 P1 안내의 기관과 실제 종료 적용 번호가 검증 범위와 같아야 한다")
    void scope() {
        activate();
        endWithNotice();
        assertThat(accept(1, "001")).isEqualTo("VERIFIED");
        jdbc.sql("UPDATE migration_guidance SET legacy_org_id='OTHER'").update();
        assertThat(candidates()).isEmpty();
        jdbc.sql("UPDATE migration_guidance SET legacy_org_id='ORG'").update();
        assertThat(candidates()).containsExactly("pending");
        jdbc.sql("UPDATE tenant_followup SET applied_no=4 WHERE tenant_id='001'")
                .update();
        assertThat(candidates()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-08 D-ACC-84 검증된 명단에 남은 등록 후 보류 건은 안내 후보에서도 제외한다")
    void heldNotice() {
        holdFirstRegistration();
        activate();
        endWithNotice();
        assertThat(accept(1, "001")).isEqualTo("VERIFIED");
        assertThat(candidates()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-08 D-ACC-67 안내 승인 기한이 남아도 회원별 보관 기한이 지나면 제외한다")
    void memberDeadline() {
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '3 years' WHERE tenant_id='001'")
                .update();
        activate();
        endWithNotice();
        assertThat(accept(1, "001")).isEqualTo("VERIFIED");
        assertThat(candidates()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-08 안내 행을 철회하면 같은 명단을 다시 확인해도 안내가 되살아나지 않는다")
    void removedNotice() {
        activate();
        endWithNotice();
        assertThat(accept(1, "001")).isEqualTo("VERIFIED");
        assertThat(candidates()).containsExactly("pending");
        jdbc.sql("DELETE FROM migration_guidance WHERE request_id='001'").update();
        assertThat(accept(1, "001")).isEqualTo("VERIFIED");
        assertThat(candidates()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-08 정리 전에도 안내 승인 기한이 지나면 제외한다")
    void expiredNotice() {
        activate();
        endWithNotice();
        assertThat(accept(1, "001")).isEqualTo("VERIFIED");
        assertThat(candidates()).containsExactly("pending");
        jdbc.sql("UPDATE migration_guidance SET expires_at=now()").update();
        assertThat(candidates()).isEmpty();
    }

    @Test
    @DisplayName("F-ACC-08 탈퇴가 확정되면 검증된 명단과 안내 행이 남아도 이전 응답을 제공하지 않는다")
    void withdrawnNotice() throws Exception {
        activate();
        endWithNotice();
        assertThat(accept(1, "001")).isEqualTo("VERIFIED");
        assertThat(candidates()).containsExactly("pending");
        jdbc.sql("""
            UPDATE account SET status='WITHDRAWN',withdrawn_at=now(),login_id=NULL,password_hash=NULL
            WHERE account_id='pending'
            """).update();
        assertThat(candidates()).isEmpty();
        profile("pending")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    @DisplayName("F-ACC-08 같은 지역의 유효한 두 기관은 각 기관명과 서비스명을 따로 제공한다")
    void sameRegion() throws Exception {
        anotherAgency("OTHER");
        activate();
        profile("pending")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.migrationSources.length()").value(3))
                .andExpect(jsonPath("$.data.migrationSources[0].tenantId").value("001"))
                .andExpect(jsonPath("$.data.migrationSources[0].orgName").value("가람공단"))
                .andExpect(jsonPath("$.data.migrationSources[1].tenantId").value("001"))
                .andExpect(jsonPath("$.data.migrationSources[1].orgName").value("다온공단"))
                .andExpect(jsonPath("$.data.migrationSources[1].serviceName").value("다온자전거"));
    }

    private void anotherAgency(String org) {
        jdbc.sql("INSERT INTO migration_agency(tenant_id,legacy_org_id) VALUES ('001',?)")
                .param(org)
                .update();
        jdbc.sql("INSERT INTO migration_scope(tenant_id,migration_id,legacy_org_id) VALUES ('001','second',?)")
                .param(org)
                .update();
        jdbc.sql("""
            INSERT INTO migration_check(check_id,tenant_id,legacy_org_id,service_name,closure_ref,status,snapshot_version)
            VALUES ('second','001',?,'다온자전거','ref','DONE','1')
            """).param(org).update();
        jdbc.sql("""
            INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,retention_years,retention_final_id,retention_previous_id,retention_source_version)
            VALUES ('second','001','OTHER',repeat('e',64),3,'f1','roster','v1')
            """).update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,identity_key,identity_key_version,result,input_hash)
            VALUES ('second','second','001',repeat('a',64),1,repeat('b',64),1,'CLEAR',repeat('e',64))
            """).update();
        jdbc.sql("""
            INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,first_result,final_result,status,account_id)
            VALUES ('second','001','second','second','second',repeat('e',64),'LINKED','LINKED','REGISTERED','pending')
            """).update();
    }

    @Test
    @DisplayName("F-ACC-08 D-ACC-67 · 만료된 기관만 제외하고 같은 지역의 다른 유효한 기관은 남긴다")
    void expiredAgency() throws Exception {
        anotherAgency("OTHER");
        jdbc.sql("UPDATE migration_agency SET retention_until=now() WHERE tenant_id='001' AND legacy_org_id='ORG'")
                .update();
        activate();
        profile("pending")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.migrationSources.length()").value(2))
                .andExpect(jsonPath("$.data.migrationSources[0].tenantId").value("001"))
                .andExpect(jsonPath("$.data.migrationSources[0].orgName").value("다온공단"))
                .andExpect(jsonPath("$.data.migrationSources[1].tenantId").value("002"));
    }

    @Test
    @DisplayName("F-ACC-08 E1 · 승인 표시명이 빠지면 기관 번호나 일부 목록 대신 기본 정보와 이관 조회 불가를 돌려준다")
    void missingName() throws Exception {
        anotherAgency("UNKNOWN");
        activate();
        profile("pending")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("이나루"))
                .andExpect(jsonPath("$.data.loginMethods.hasPassword").value(true))
                .andExpect(jsonPath("$.data.migrationSources").isEmpty())
                .andExpect(jsonPath("$.data.migrationNotices").isEmpty())
                .andExpect(jsonPath("$.data.isMigrationInfoAvailable").value(false));
    }

    @Test
    @DisplayName("F-ACC-08 E1 · 이관 자료만 잠겨 있으면 기본 정보와 로그인 수단을 유지하고 재조회로 복구한다")
    @Timeout(10)
    void migrationReadFailure() throws Exception {
        activate();
        try (var lock = dataSource.getConnection();
                var statement = lock.createStatement()) {
            lock.setAutoCommit(false);
            statement.execute("LOCK TABLE migration_agency IN ACCESS EXCLUSIVE MODE");
            profile("pending")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.name").value("이나루"))
                    .andExpect(jsonPath("$.data.loginMethods.hasPassword").value(true))
                    .andExpect(jsonPath("$.data.migrationSources").isEmpty())
                    .andExpect(jsonPath("$.data.migrationNotices").isEmpty())
                    .andExpect(jsonPath("$.data.isMigrationInfoAvailable").value(false));
            lock.rollback();
        }
        profile("pending")
                .andExpect(jsonPath("$.data.isMigrationInfoAvailable").value(true))
                .andExpect(jsonPath("$.data.migrationSources.length()").value(2));
    }

    @Test
    @DisplayName("F-ACC-08 E1 · 계정 원본 잠금으로 조회가 지연되면 이전 응답 없이 503으로 답한다")
    @Timeout(10)
    void accountReadFailure() throws Exception {
        profile("regular").andExpect(status().isOk());
        try (var lock = dataSource.getConnection();
                var statement = lock.createStatement()) {
            lock.setAutoCommit(false);
            statement.execute("LOCK TABLE account IN ACCESS EXCLUSIVE MODE");
            profile("regular")
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"))
                    .andExpect(jsonPath("$.data").doesNotExist());
            lock.rollback();
        }
    }

    @Test
    @DisplayName("F-ACC-08 두 시민이 동시에 조회해도 각자의 본인 정보와 이관 목록만 돌려준다")
    void concurrentProfiles() {
        activate();
        var results = ConcurrentCalls.together(
                () -> profile("regular")
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.name").value("김모두"))
                        .andExpect(jsonPath("$.data.migrationSources").isEmpty()),
                () -> profile("pending")
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.name").value("이나루"))
                        .andExpect(jsonPath("$.data.migrationSources.length()").value(2)));
        assertThat(results).allSatisfy(result -> assertThat(result.error()).isNull());
    }
}
