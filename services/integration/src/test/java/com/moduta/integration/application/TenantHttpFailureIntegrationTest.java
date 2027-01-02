package com.moduta.integration.application;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.*;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
class TenantHttpFailureIntegrationTest {
    private static final String PATH = "/internal/tenant/tenants/001/status";
    private static final String READY = """
            {"tenantId":"001","operationStatus":"READY","appliedNo":2,"latestChangeNo":2,
             "appliedAt":"2026-12-28T00:00:00Z","checkedAt":"2026-12-28T00:01:00Z",
             "flags":{"isAssetRegistrationAllowed":true}}
            """;

    @RegisterExtension
    static final WireMockExtension SOURCE = WireMockExtension.newInstance().build();

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.tenant.central", SOURCE::getPort);
        registry.add("moduta.local.ports.station.region-001", SOURCE::getPort);
        registry.add("moduta.local.ports.bike.region-001", SOURCE::getPort);
    }

    @Autowired
    AssetPermission permission;

    @Autowired
    AssetRefusals refusals;

    @Autowired
    RunTenantFollowups runner;

    @Autowired
    JdbcClient db;

    @Autowired
    JsonMapper json;

    private int count(String table) {
        return db.sql("select count(*) from " + table).query(Integer.class).single();
    }

    private void failWithoutResponse() {
        SOURCE.stubFor(get(urlPathEqualTo(PATH)).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
    }

    @Test
    @DisplayName("F-ITG-15 실제 HTTP 무응답은 한도에서 ROOT 경보를 내고 503은 연속 무응답을 끊는다")
    void alertOnlyForNoResponse() {
        permission.apply(json.readTree(READY));
        failWithoutResponse();
        runner.execute();
        assertThat(count("recovery_task where timeout_count=1")).isEqualTo(3);
        db.sql("update recovery_task set timeout_count=10, attempts=10, next_attempt_at=now()")
                .update();
        SOURCE.stubFor(get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(503)));
        runner.retryDue();
        assertThat(count("recovery_task where timeout_count=0 and status='WAITING' and attempts=11"))
                .isEqualTo(3);
        assertThat(count("alert_request")).isZero();
        failWithoutResponse();
        db.sql("update recovery_task set timeout_count=10, next_attempt_at=now()")
                .update();
        runner.retryDue();
        assertThat(count("recovery_task where timeout_count=11 and reason_code='ITG_RETRY_EXHAUSTED'"))
                .isEqualTo(3);
        assertThat(count("alert_request where kind='EXHAUSTED'")).isEqualTo(3);
        assertThat(count("outbox_event where event_type='EV-COM-01' and payload->>'target'='ROOT'"))
                .isEqualTo(3);
    }

    @Test
    @DisplayName("F-ITG-01 E1 실제 무응답과 503은 거절 후 재확인하고 403은 재확인하지 않는다")
    void rejectedNotice() {
        var manifest = new ReceiveAssets.Manifest(
                "001",
                "CFG",
                "SEOUL",
                "SYS",
                "V1",
                "V1",
                "BEACON",
                "V1",
                "B1",
                OffsetDateTime.parse("2099-01-01T00:00:00Z"),
                List.of());
        String hash = "a".repeat(64);
        failWithoutResponse();
        assertThatThrownBy(() -> refusals.check(manifest, hash))
                .isInstanceOfSatisfying(
                        RemoteCallException.class,
                        error -> assertThat(error.isNoResponse()).isTrue());
        assertThat(refusals.waiting(manifest)).isTrue();
        for (int status : new int[] {503, 403}) {
            SOURCE.stubFor(get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(status)));
            assertThatThrownBy(() -> refusals.check(manifest, hash))
                    .isInstanceOfSatisfying(
                            RemoteCallException.class,
                            error -> assertThat(error.getStatus()).isEqualTo(status));
            assertThat(refusals.waiting(manifest)).isEqualTo(status == 503);
        }
        assertThat(count("exception_case where notice_reason='DENIED'")).isOne();
        assertThat(count("asset_submission")).isZero();
    }

    @Autowired
    ApplyAssets assets;

    @Autowired
    ReceiveAssets receive;

    private String prepareJob() {
        SOURCE.stubFor(get(urlPathEqualTo(PATH)).willReturn(okJson("{\"data\":" + READY + "}")));
        db.sql("""
insert into source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,mapping_version,location_ref,valid_from,is_number_reused)
values('CFG','SEOUL','SYS','BEACON','V1','V1','001/assets/beacon/SEOUL',now()-interval '1 day',false)
""").update();
        var item = new ReceiveAssets.FileEntry("BEACON", "a.csv", 12, 1, "a".repeat(64));
        String id = receive.execute(
                new ReceiveAssets.Manifest(
                        "001",
                        "CFG",
                        "SEOUL",
                        "SYS",
                        "V1",
                        "V1",
                        "BEACON",
                        "V1",
                        "B1",
                        OffsetDateTime.parse("2099-01-01T00:00:00Z"),
                        List.of(item)),
                "001/assets/beacon/SEOUL");
        db.sql("update asset_submission set status='READY',job_id='job' where submission_id=?")
                .param(id)
                .update();
        db.sql(
                        "insert into asset_row(row_id,stage_id,line_no,source_key,validated_data,status) select 'r',stage_id,2,'001-B1','{}','VALID' from asset_stage where submission_id=?")
                .param(id)
                .update();
        return id;
    }

    @Test
    @DisplayName("F-ITG-04 E3 Station HTTP 503은 연속 무응답을 끊고 무응답 한도에만 경보를 요청한다")
    void stationTimeout() {
        String id = prepareJob();
        var path = urlPathEqualTo("/internal/station/import-jobs/job/results");
        db.sql("update asset_stage set timeout_count=10").update();
        SOURCE.stubFor(get(path).willReturn(aResponse().withStatus(503)));
        assertThatThrownBy(() -> assets.execute(id)).isInstanceOf(RemoteCallException.class);
        assertThat(count("asset_stage where timeout_count=0")).isOne();
        assertThat(count("alert_request")).isZero();
        db.sql("update asset_submission set next_attempt_at=null").update();
        db.sql("update asset_stage set timeout_count=10").update();
        SOURCE.stubFor(get(path).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
        assertThatThrownBy(() -> assets.execute(id)).isInstanceOf(RemoteCallException.class);
        assertThat(count("asset_submission where status='HELD'")).isOne();
        assertThat(count("alert_request where kind='EXHAUSTED'")).isOne();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"STN_IMPORT_CONFLICT", "STN_REGISTRATION_BLOCKED"})
    @DisplayName("F-ITG-04 E5 HTTP 409는 내용 충돌과 운영 종료를 구분한다")
    void stationConflict(String code) {
        String id = prepareJob();
        SOURCE.stubFor(
                get(urlPathEqualTo("/internal/station/import-jobs/job/results")).willReturn(okJson("""
{"data":{"jobId":"job","stage":"BEACON","status":"NOT_RECEIVED","writesBlocked":false}}
""")));
        SOURCE.stubFor(post(urlPathEqualTo("/internal/station/import-jobs/job/batches"))
                .willReturn(aResponse()
                        .withStatus(409)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":\"" + code + "\"}")));
        assertThatThrownBy(() -> assets.execute(id)).isInstanceOf(RemoteCallException.class);
        if (code.equals("STN_IMPORT_CONFLICT")) {
            assertThat(count("exception_case where error_class='ITG_JOB_CONTENT_CONFLICT'"))
                    .isOne();
            assertThat(count("asset_submission where status='HELD' and next_attempt_at is null"))
                    .isOne();
        } else {
            assertThat(count("exception_case where error_class='ITG_ASSET_PAUSED'"))
                    .isOne();
            assets.execute(id);
            SOURCE.verify(1, postRequestedFor(urlPathEqualTo("/internal/station/import-jobs/job/batches")));
            SOURCE.verify(2, getRequestedFor(urlPathEqualTo("/internal/station/import-jobs/job/results")));
        }
    }
}
