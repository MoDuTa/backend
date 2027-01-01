package com.moduta.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.integration.application.*;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@IntegrationTest
// Keep the second schema pristine for IntegrationUpgradeTest.
@SpringBootTest
class DaejeonInboxTest {
    @Autowired
    org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    AssetPermission permission;

    @Autowired
    ReceiveAssets assets;

    @Autowired
    ConvertStations conversion;

    @Autowired
    tools.jackson.databind.json.JsonMapper json;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.moduta.integration.infra.TenantClient tenant;

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("F-ITG-06·13 대전 공개 자료와 보완 좌표를 함께 접수한다")
    void daejeon(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        org.mockito.Mockito.doReturn("002").when(permission).region();
        var source = """
{"data":{"tenantId":"002","operationStatus":"PAUSED","appliedNo":3,"latestChangeNo":3,"appliedAt":"2026-12-28T00:00:00Z","checkedAt":"2026-12-28T00:01:00Z","flags":{"isAssetRegistrationAllowed":true}}}
""";
        org.mockito.Mockito.when(tenant.status("002")).thenReturn(json.readTree(source));
        jdbc.sql("""
insert into source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,mapping_version,location_ref,valid_from,is_number_reused)
select kind,'DAEJEON','SYS',kind,'V1','V1','002/assets/dataset/DAEJEON',now()-interval '1 day',false from (values ('PUBLIC'),('DATASET')) as kinds(kind)
""").update();
        var dir = java.nio.file.Files.createDirectories(root.resolve("002/assets/dataset/DAEJEON/V1/B1"));
        var src = new com.moduta.integration.application.ConvertStations.Source(
                "PUBLIC", "file", "V1", "B1", java.time.OffsetDateTime.parse("2026-01-01T00:00:00Z"), "proof", "V1");

        var rows = List.of(new PublicStations.Input(
                "3000000000",
                "DAEJEON",
                java.util.Map.of("번호", "12", "대여소명", "역", "주소", "대전"),
                java.util.Map.of(
                        "latitude",
                        "36",
                        "longitude",
                        "127",
                        "districtCode",
                        "30110",
                        "adminDongCode",
                        "3011010100",
                        "rackCount",
                        "20"),
                false));
        var dataset = new ReceiveAssets.Manifest(
                "002",
                "DATASET",
                "DAEJEON",
                "SYS",
                "V1",
                "V1",
                "DATASET",
                "V1",
                "B1",
                java.time.OffsetDateTime.parse("2099-01-01T00:00:00Z"),
                List.of());
        var notice = new com.moduta.integration.infra.PublicStationInbox.Notice(src, rows, dataset);
        java.nio.file.Files.writeString(
                dir.resolve("bike.csv"),
                "sourceBikeId,bikeType,devicePublicKey\nB1,일반,"
                        + java.util.Base64.getEncoder().encodeToString(new byte[32]));
        java.nio.file.Files.write(dir.resolve("public.json"), json.writeValueAsBytes(notice));
        var inbox = new com.moduta.integration.infra.PublicStationInbox(
                root.toString(), "002:30110:3011010100", conversion, assets, permission, json, jdbc);

        inbox.poll();
        assertThat(jdbc.sql("select count(*) from asset_submission")
                        .query(Integer.class)
                        .single())
                .isOne();
    }
}
