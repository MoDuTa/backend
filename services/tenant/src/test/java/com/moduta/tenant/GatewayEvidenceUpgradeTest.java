package com.moduta.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.testsupport.IntegrationTest;
import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-TNT-12 정리 확인. 이전 판의 GATEWAY 이력을 새 승인 증빙과 구분한다. */
@IntegrationTest
@SpringBootTest
@Import(TenantStatusRefreshTestConfiguration.class)
class GatewayEvidenceUpgradeTest {
    @Test
    @DisplayName("F-TNT-12 기존 정리 확인 이력은 보존하되 EV-INF-04가 없는 증빙을 만들지 않는다")
    void upgrade(@Value("${spring.flyway.url}") String url, @Value("${spring.flyway.password}") String password)
            throws Exception {
        String target = url.replaceFirst("/moduta(?=[?]|$)", "/tenant_gateway_upgrade");
        assertThat(target).isNotEqualTo(url);
        try (var db = DriverManager.getConnection(url, "test", "test");
                var admin = db.createStatement()) {
            admin.execute("CREATE DATABASE tenant_gateway_upgrade OWNER central_tenant_flyway");
            try {
                var config = Flyway.configure()
                        .dataSource(target, "central_tenant_flyway", password)
                        .defaultSchema("central_tenant")
                        .schemas("central_tenant")
                        .locations("classpath:db/common", "classpath:db/migration");
                var previous = config.target("202612311654").load();
                previous.migrate();
                var jdbc = JdbcClient.create(previous.getConfiguration().getDataSource());
                jdbc.sql("""
                    INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,
                      north_latitude,east_longitude,operation_status,deployment_status,master_issuance_status,
                      status_reason,status_actor_role,termination_type,ended_at,cleanup_completed_at)
                    VALUES ('001','시험시','0123456789',35,125,36,126,'ENDED','COMPLETED','NOT_ISSUED',
                      '종료','CENTRAL_MASTER','NORMAL',now(),now())
                    """).update();
                jdbc.sql("""
                    INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,evidence_ref,checked_at)
                    VALUES ('001','GATEWAY','previous','PASS','old',now())
                    """).update();
                config.target("202701010938").load().migrate();
                assertThat(jdbc.sql("""
                        SELECT evidence_ref FROM decommission_check_history WHERE tenant_id='001'
                          AND check_type='GATEWAY' AND status='PASS' AND target_key='previous'
                        """).query(String.class).single()).isEqualTo("old");
                assertThat(jdbc.sql("SELECT count(*) FROM gateway_evidence")
                                .query(Integer.class)
                                .single())
                        .isZero();
            } finally {
                admin.execute("DROP DATABASE tenant_gateway_upgrade");
            }
        }
    }
}
