package com.moduta.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    com.moduta.integration.infra.TenantClient tenant;

    @Autowired
    tools.jackson.databind.json.JsonMapper json;

    @Test
    @DisplayName("F-ITG-01·05 운영 중지의 등록 허용, 중복 재접수, 종료 이후 접수 차단")
    void assetPermission() {
        prepare();
        String id = assets.execute(manifest, prefix);
        assertThat(assets.execute(manifest, prefix)).isEqualTo(id);
        assertThat(jdbc.sql("select accepted_change_no from asset_submission")
                        .query(Long.class)
                        .single())
                .isEqualTo(3);
        org.mockito.Mockito.when(tenant.status("001"))
                .thenReturn(json.readTree(source.replace("PAUSED", "ENDED").replace(":3,", ":4,")));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> assets.execute(manifest, prefix))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.sql("select count(*) from asset_stage")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    private String source = "";
    private String prefix = "";
    private com.moduta.integration.application.ReceiveAssets.Manifest manifest;

    @Autowired
    com.moduta.integration.application.AssetPermission permission;

    @Autowired
    com.moduta.integration.infra.TenantStatusListener listener;

    private void prepare() {
        jdbc.sql("""
 insert into source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,mapping_version,location_ref,valid_from,is_number_reused)
 values('CFG','SEOUL','SYS','BEACON','V1','V1','001/assets/beacon/SEOUL',now()-interval '1 day',false)
 """).update();
        source = """
 {"data":{"tenantId":"001","operationStatus":"PAUSED","appliedNo":3,"latestChangeNo":3,"appliedAt":"2026-12-28T00:00:00Z","checkedAt":"2026-12-28T00:01:00Z","flags":{"isAssetRegistrationAllowed":true}}}
 """;
        org.mockito.Mockito.when(tenant.status("001")).thenReturn(json.readTree(source));
        var file = new com.moduta.integration.application.ReceiveAssets.FileEntry(
                "BEACON", "a.csv", 12, 1, "a".repeat(64));
        manifest = new com.moduta.integration.application.ReceiveAssets.Manifest(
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
        prefix = "001/assets/beacon/SEOUL";
    }

    @Test
    @DisplayName("F-ITG-01 동일 판의 파일 내용 충돌 차단")
    void conflict() {
        prepare();
        assets.execute(manifest, prefix);
        var different = json.readValue(
                json.writeValueAsString(manifest).replace("a".repeat(64), "b".repeat(64)),
                com.moduta.integration.application.ReceiveAssets.Manifest.class);
        assertThatThrownBy(() -> assets.execute(different, prefix)).hasMessage("동일 판 내용 충돌");
        assertThat(jdbc.sql("select count(*) from asset_submission")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ITG-01 E1 원본 무응답 시 기존 허용 사본으로 접수하지 않는다")
    void noResponse() {
        prepare();
        permission.refresh();
        org.mockito.Mockito.when(tenant.status("001"))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"));
        assertThatThrownBy(() -> assets.execute(manifest, prefix))
                .isInstanceOf(org.springframework.web.client.ResourceAccessException.class);
        assertThat(jdbc.sql("select count(*) from asset_submission")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ITG-01 허용 상태라도 등록 판정이 거짓이면 거절")
    void denied() {
        prepare();
        org.mockito.Mockito.when(tenant.status("001")).thenReturn(json.readTree(source.replace("true", "false")));
        assertThatThrownBy(() -> assets.execute(manifest, prefix)).hasMessage("현재 지자체 자산 접수 불가");
    }

    @Test
    @DisplayName("F-ITG-05 더 늦은 확인 결과가 먼저 저장된 동일 번호만 재사용")
    void raced() {
        prepare();
        permission.apply(json.readTree(source.replace("00:01:00", "00:02:00")).path("data"));
        assertThat(assets.execute(manifest, prefix)).isNotBlank();
        long before = permission.refresh();
        permission.apply(json.readTree(source.replace("00:01:00", "00:03:00").replace(":3,", ":4,"))
                .path("data"));
        assertThatThrownBy(() -> permission.lock(before)).hasMessage("현재 지자체 자산 접수 불가");
        assertThat(permission.refresh()).isEqualTo(-1);
    }

    @Test
    @DisplayName("F-ITG-05 미지원 이벤트 판은 원본 호출 없이 공통 실패 처리")
    void unsupported() {
        var event = new com.moduta.common.event.EventEnvelope(
                java.util.UUID.randomUUID(),
                "EV-TNT-02",
                2,
                java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC),
                "001",
                json.createObjectNode().put("tenantId", "001"));
        assertThatThrownBy(() -> listener.handle(event))
                .isInstanceOf(com.moduta.common.event.consume.UnreadableEventException.class);
        org.mockito.Mockito.verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ITG-01 명세의 자산 경로에서 완료 목록을 읽고 원본 위치를 보존한다")
    void inbox(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws java.io.IOException {
        prepare();
        var dir = java.nio.file.Files.createDirectories(root.resolve("001/assets/beacon/SEOUL/V1/B1"));
        byte[] data = new byte[12];
        java.nio.file.Files.write(dir.resolve("a.csv"), data);
        java.nio.file.Files.writeString(
                dir.resolve("manifest.json"),
                json.writeValueAsString(manifest)
                        .replace("a".repeat(64), com.moduta.integration.application.ReceiveAssets.digest(data)));
        new com.moduta.integration.infra.LocalAssetInbox(root.toString(), assets, permission, json).poll();
        assertThat(jdbc.sql("select file_ref from asset_stage")
                        .query(String.class)
                        .single())
                .isEqualTo("001/assets/beacon/SEOUL/V1/B1/a.csv");
    }
}
