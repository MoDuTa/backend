package com.moduta.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.testsupport.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
@SpringBootTest
class IntegrationApplicationTest {

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("자기 스키마에 테이블을 만들고 뜬다")
    void startsOnOwnSchema() {
        List<String> tables = jdbc.sql("SELECT tablename FROM pg_tables WHERE schemaname = 'r001_integration'")
                .query(String.class)
                .list();

        assertThat(tables).contains("flyway_schema_history", "shedlock", "migration");
    }

    @Autowired
    com.moduta.integration.application.ReceiveAssets assets;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.moduta.integration.application.AssetPermission.Tenant tenant;

    @Autowired
    tools.jackson.databind.json.JsonMapper json;

    @Test
    @DisplayName("F-ITG-01·05 운영 중지의 등록 허용, 중복 재접수, 종료 이후 접수 차단")
    void assetPermission() {
        jdbc.sql("""
 insert into source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,mapping_version,location_ref,valid_from,is_number_reused)
 values('CFG','SEOUL','SYS','BEACON','V1','V1','001/assets/SEOUL/BEACON',now()-interval '1 day',false)
 """).update();
        String source = """
 {"data":{"tenantId":"001","operationStatus":"PAUSED","appliedNo":3,"latestChangeNo":3,"appliedAt":"2026-12-28T00:00:00Z","checkedAt":"2026-12-28T00:01:00Z","flags":{"isAssetRegistrationAllowed":true}}}
 """;
        org.mockito.Mockito.when(tenant.status("001")).thenReturn(json.readTree(source));
        var file = new com.moduta.integration.application.ReceiveAssets.FileEntry(
                "BEACON", "a.csv", 12, 1, "a".repeat(64));
        var manifest = new com.moduta.integration.application.ReceiveAssets.Manifest(
                "001",
                "CFG",
                "SEOUL",
                "SYS",
                "V1",
                "V1",
                "BEACON",
                "V1",
                "B1",
                java.time.OffsetDateTime.parse("2099-01-01T00:00:00Z"),
                List.of(file));
        String prefix = "001/assets/SEOUL/BEACON";
        String id = assets.execute(manifest, prefix);
        assertThat(assets.execute(manifest, prefix)).isEqualTo(id);
        assertThat(jdbc.sql("select accepted_change_no from asset_submission")
                        .query(Long.class)
                        .single())
                .isEqualTo(3);
        org.mockito.Mockito.when(tenant.status("001"))
                .thenReturn(json.readTree(
                        source.replace("PAUSED", "ENDED").replace(":3,", ":4,").replace("true", "false")));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> assets.execute(manifest, prefix))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.sql("select count(*) from asset_stage")
                        .query(Integer.class)
                        .single())
                .isOne();
    }
}
