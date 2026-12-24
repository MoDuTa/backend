package com.moduta.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-ITG-09·15 별도 지역의 V1 원본에 실제 Flyway 파일을 순서대로 적용한다. */
@IntegrationTest
@SpringBootTest
class IntegrationUpgradeTest {
    private static final String STATION_REVISION = "202612241445";

    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    private FluentConfiguration region() {
        return Flyway.configure()
                .dataSource(url, "r002_integration_flyway", password)
                .defaultSchema("r002_integration")
                .schemas("r002_integration")
                .createSchemas(false)
                .locations("classpath:db/common", "classpath:db/migration")
                .placeholders(java.util.Map.of("tenantId", "002"));
    }

    @Test
    @DisplayName("F-ITG-04·09·15 기존 판 오류를 임의 보정하지 않고 V1 등록·대기·정정 전 자료를 보존한다")
    void upgrade() {
        var v1 = region().target("1").load();
        v1.migrate();
        var db = JdbcClient.create(v1.getConfiguration().getDataSource());
        var data = new MigrationFixtures(db);
        data.tenant("1 day");
        data.roster();
        data.origin("pending", true);
        data.origin("linked", false);
        data.origin("confirmed", false);
        data.origin("transition", true);
        db.sql(
                        "UPDATE member_origin SET first_login_confirmed_at=now(),first_login_source='RECHECK' WHERE origin_id='confirmed'")
                .update();
        data.member("m1", "roster", "pending");
        data.member("m2", "roster", "linked");
        data.member("held", "roster", "transition");
        db.sql("""
                UPDATE migration_member SET transfer_refused_at=now(),status='HELD',hold_reason='ITG_TRANSFER_BLOCKED'
                WHERE member_id='held'
                """).update();
        data.register("m1", "pending", "CREATED");
        data.register("m2", "linked", "LINKED");
        data.source();
        db.sql("""
                INSERT INTO conversion(conversion_id,bundle_id,source_version,config_id,source_ref,as_of,region_ref,mapping_version,status)
                VALUES ('c','bundle','v1','config','original',now(),'region','1','READY')
                """).update();
        db.sql("""
                INSERT INTO converted_field(field_id,conversion_id,line_no,field_name,source_ref,converted_value,disposition)
                VALUES ('original','c',1,'stationNo','original','ST0003','EXISTING')
                """).update();

        // V1에서 허용한 근거 없는 확정본은 관리자가 원본을 대조하기 전까지 차단한다.
        data.batch("final", null, "FINAL");
        region().target("202612241442").load().migrate();
        // 기존 애플리케이션이 자료 채우기 전에 대기를 해제한 경우에도 과거 이력을 보존한다.
        db.sql("UPDATE member_origin SET is_first_login_pending=false WHERE origin_id='transition'")
                .update();
        // 이후 추가될 파일의 제약이 이 PR의 기존 행 검증에 섞이지 않게 한다.
        var candidate = region().target(STATION_REVISION).load();
        assertThatThrownBy(candidate::migrate)
                .isInstanceOf(FlywayException.class)
                .rootCause()
                .hasMessageContaining("검증된 이전 판");
        assertThat(db.sql("SELECT previous_id IS NULL FROM migration WHERE migration_id='final'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        db.sql("UPDATE migration SET previous_id='roster' WHERE migration_id='final'")
                .update();

        // V1의 집계 제약은 제외 회원 수가 NULL인 경우를 허용했다. 0으로 추정하지 않는다.
        db.sql("UPDATE migration SET org_excluded_members=NULL WHERE migration_id='roster'")
                .update();
        assertThatThrownBy(candidate::migrate)
                .isInstanceOf(FlywayException.class)
                .rootCause()
                .hasMessageContaining("기관 제외 회원 수(org_excluded_members)");
        assertThat(db.sql("SELECT org_excluded_members IS NULL FROM migration WHERE migration_id='roster'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        db.sql("UPDATE migration SET org_excluded_members=0 WHERE migration_id='roster'")
                .update();

        // 현재 판이 하나여도 두 확정본이 같은 이전 판을 가리킬 수 있다.
        db.sql("UPDATE migration SET is_current=false WHERE migration_id='final'")
                .update();
        data.batch("revision", "roster", "FINAL");
        assertThatThrownBy(candidate::migrate)
                .isInstanceOf(FlywayException.class)
                .rootCause()
                .hasMessageContaining("같은 이전 판을 참조하는 검증 완료 확정본");
        assertThat(db.sql("SELECT count(*) FROM migration WHERE previous_id='roster' AND status='VERIFIED'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        db.sql("UPDATE migration SET previous_id='final' WHERE migration_id='revision'")
                .update();

        assertThatThrownBy(candidate::migrate)
                .isInstanceOf(FlywayException.class)
                .rootCause()
                .hasMessageContaining("기존 철회 건");
        assertThat(db.sql("SELECT status FROM migration_member WHERE member_id='held'")
                        .query(String.class)
                        .single())
                .isEqualTo("HELD");
        db.sql("""
                UPDATE migration_member SET status='ENDED',end_reason='WITHDRAWN',ended_at=now(),hold_reason=NULL
                WHERE member_id='held'
                """).update();
        candidate.migrate();
        candidate.validate();
        assertThat(region().target(STATION_REVISION).load().migrate().migrationsExecuted)
                .isZero();

        assertThat(db.sql("SELECT origin_id FROM member_origin WHERE was_first_login_pending")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("pending", "confirmed", "transition");
        assertThat(db.sql("""
                SELECT count(*) FROM member_origin WHERE first_login_completed_at IS NULL AND login_checked_at IS NULL
                    AND purge_check_started_at IS NULL AND NOT purge_login_verified
                """).query(Integer.class).single()).isEqualTo(4);
        assertThat(db.sql("SELECT account_result FROM transfer_request WHERE status='STORED'")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("CREATED", "LINKED");
        assertThat(db.sql("""
                SELECT converted_value FROM converted_field WHERE station_identity_id IS NULL AND effective_at IS NULL
                    AND approved_at IS NULL AND supersedes_field_id IS NULL
                """).query(String.class).single()).isEqualTo("ST0003");
        assertThat(db.sql("""
                SELECT count(*) FROM pg_proc WHERE pronamespace=current_schema()::regnamespace
                 AND proname IN ('guard_final_scope','guard_origin_user','guard_member_basis','guard_transfer_target')
                 AND array_to_string(proconfig, ',') LIKE '%pg_catalog, r002_integration, pg_temp%'
                """).query(Integer.class).single()).isEqualTo(4);
    }
}
