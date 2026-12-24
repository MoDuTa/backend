package com.moduta.tenant;

import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.RedisTestConfiguration;
import com.moduta.tenant.infra.client.MasterClient;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** F-TNT-01 지자체 등록, F-TNT-07 정보 수정, F-TNT-16 MASTER 발급 */
// Testcontainers 첫 연결 대기 시간은 Policy 통합 시험과 같다. 운영 연결 제한과 분리한다.
@SpringBootTest(properties = {"spring.data.redis.connect-timeout=3s", "spring.data.redis.timeout=3s"})
@IntegrationTest
@AutoConfigureMockMvc
@Import(RedisTestConfiguration.class)
class TenantRegistrationIntegrationTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    com.moduta.tenant.infra.client.MasterClient account;

    private static final String BASE = "/central/tenant/tenants";
    private static final String FORM = """
 {"tenantName":"테스트시","officialCode":"0123456789","documentNo":"문서01","receivedOn":"2026-12-23",
 "mapBounds":{"southLatitude":35,"northLatitude":36,"westLongitude":126,"eastLongitude":127}}
 """;

    private org.springframework.test.web.servlet.ResultActions register(String key, String form) throws Exception {
        return mvc.perform(post(BASE)
                .with(fromGateway().user(UserRole.CENTRAL_MASTER, "central"))
                .header("Idempotency-Key", key)
                .contentType("application/json")
                .content(form));
    }

    @Test
    @DisplayName("F-TNT-01 등록을 재시도해도 하나의 작업과 두 이벤트만 기록한다")
    void registerOnce() throws Exception {
        register("one", FORM)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.deploymentStatus").value("WAITING"))
                .andExpect(jsonPath("$.data.isDeploymentRequested").value(false));
        register("one", FORM)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.isDeploymentRequested").value(false));
        register("one", FORM.replace("문서01", "문서02"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TNT_IDEMPOTENCY_KEY_CONFLICT"));
        register("two", FORM)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TNT_DUPLICATE_TENANT"));
        assertThat(jdbc.sql("SELECT event_type FROM outbox_event")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("EV-TNT-01", "EV-TNT-06");
        assertThat(jdbc.sql("SELECT count(*) FROM infrastructure_job")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-TNT-01 잘못된 영역과 소진된 번호를 거절한다")
    void invalid() throws Exception {
        register("a", FORM.replace("35", "37")).andExpect(status().isBadRequest());
        jdbc.sql("UPDATE tenant_counter SET last_issued=999").update();
        register("b", FORM)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TNT_NUMBER_EXHAUSTED"));
    }

    @Test
    @DisplayName("F-TNT-07 이름이 같으면 이벤트를 보내지 않고 오래된 수정은 거절한다")
    void edit() throws Exception {
        register("one", FORM).andExpect(status().isCreated());
        var user = fromGateway().user(UserRole.CENTRAL_MASTER, "central");
        for (String name : List.of("테스트시", "새이름"))
            mvc.perform(patch(BASE + "/001")
                            .with(user)
                            .contentType("application/json")
                            .content("""
 {"expectedVersion":1,"tenantName":"%s"}
 """.formatted(name)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.isChanged").value(name.equals("새이름")));
        mvc.perform(patch(BASE + "/001")
                        .with(user)
                        .contentType("application/json")
                        .content("""
 {"expectedVersion":1,"tenantName":"충돌"}
 """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TNT_VERSION_CONFLICT"));
        assertThat(jdbc.sql("""
                SELECT message_key='001' AND tenant_id='001' AND topic='central.tenant.info-changed'
                    AND payload='{"tenantId":"001","tenantName":"새이름","infoChangeNo":2,"changedFields":["NAME"]}'::jsonb
                FROM outbox_event WHERE event_type='EV-TNT-03'
                """).query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT count(*) FROM operation_change_detail")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-TNT-16 배포 전 거절, 응답 유실 후 같은 지자체 계정의 ID만 확인한다")
    void master() throws Exception {
        register("one", FORM).andExpect(status().isCreated());
        issue(1).andExpect(status().isConflict());
        verifyNoInteractions(account);
        jdbc.sql("UPDATE infrastructure_job SET status='COMPLETED',checked_at=now()")
                .update();
        jdbc.sql("UPDATE tenant SET deployment_status='COMPLETED'").update();
        when(account.issue(any()))
                .thenThrow(com.moduta.common.core.error.RemoteCallException.noResponse(
                        "account", new java.io.IOException()))
                .thenReturn(com.moduta.common.core.response.ApiResponse.of(
                        new com.moduta.tenant.infra.client.MasterClient.Result(
                                "ALREADY_EXISTS", "member", "tnt_001_master", null, null)));
        issue(1).andExpect(status().isOk()).andExpect(jsonPath("$.data.result").value("UNKNOWN"));
        issue(2).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("EXISTING"))
                .andExpect(jsonPath("$.data.temporaryPassword").isEmpty());
        assertThat(issuanceResults()).containsExactly("UNKNOWN", "EXISTING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"EDIT", "UNKNOWN", "EXISTING"})
    @DisplayName("F-TNT-16 최초 발급 거절은 정보 수정과 무관하게 미발급으로 복구하고 후속 발급 결과는 보존한다")
    void delayedRejection(String concurrentAction) throws Exception {
        register("one", FORM).andExpect(status().isCreated());
        jdbc.sql("UPDATE infrastructure_job SET status='COMPLETED',checked_at=now()")
                .update();
        jdbc.sql("UPDATE tenant SET deployment_status='COMPLETED'").update();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(account.issue(any()))
                .thenAnswer(call -> {
                    started.countDown();
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                    throw RemoteCallException.error("account", 400, "ACC_MANAGER_NAME_INVALID");
                })
                .thenAnswer(call -> {
                    if ("UNKNOWN".equals(concurrentAction))
                        throw RemoteCallException.noResponse("account", new java.io.IOException());
                    return ApiResponse.of(
                            new MasterClient.Result("ALREADY_EXISTS", "member", "tnt_001_master", null, null));
                });
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> issue(1));
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                if ("EDIT".equals(concurrentAction)) {
                    mvc.perform(patch(BASE + "/001")
                                    .with(fromGateway().user(UserRole.CENTRAL_MASTER, "central"))
                                    .contentType("application/json")
                                    .content("""
                            {"expectedVersion":2,"mapBounds":{"southLatitude":34,"northLatitude":36,"westLongitude":126,"eastLongitude":127}}
                            """))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.data.version").value(3));
                } else {
                    issue(2).andExpect(status().isOk())
                            .andExpect(jsonPath("$.data.result").value(concurrentAction));
                }
            } finally {
                release.countDown();
            }
            first.get(10, TimeUnit.SECONDS)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("TNT_MANAGER_NAME_REJECTED"));
        }
        var detail = mvc.perform(get(BASE + "/001").with(fromGateway().user(UserRole.CENTRAL_MASTER, "central")))
                .andExpect(status().isOk());
        if ("EDIT".equals(concurrentAction)) {
            detail.andExpect(jsonPath("$.data.masterIssuanceStatus").value("NOT_ISSUED"))
                    .andExpect(jsonPath("$.data.mapBounds.southLatitude").value(34.0))
                    .andExpect(jsonPath("$.data.version").value(4));
            assertThat(issuanceResults()).containsExactly("REJECTED");
        } else {
            detail.andExpect(jsonPath("$.data.masterIssuanceStatus")
                    .value("EXISTING".equals(concurrentAction) ? "ISSUED" : "UNKNOWN"));
            assertThat(issuanceResults()).containsExactly("REJECTED", concurrentAction);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-TNT-16 최초 발급과 재확인이 모두 거절되면 응답 순서와 관계없이 마지막 거절 때 미발급으로 복구한다")
    void overlappingRejections(boolean originalFirst) throws Exception {
        register("one", FORM).andExpect(status().isCreated());
        jdbc.sql("UPDATE infrastructure_job SET status='COMPLETED',checked_at=now()")
                .update();
        jdbc.sql("UPDATE tenant SET deployment_status='COMPLETED'").update();
        var originalStarted = new CountDownLatch(1);
        var retryStarted = new CountDownLatch(1);
        var releaseLast = new CountDownLatch(1);
        when(account.issue(any()))
                .thenAnswer(call -> {
                    originalStarted.countDown();
                    var waitFor = originalFirst ? retryStarted : releaseLast;
                    assertThat(waitFor.await(10, TimeUnit.SECONDS)).isTrue();
                    throw RemoteCallException.error("account", 400, "ACC_MANAGER_NAME_INVALID");
                })
                .thenAnswer(call -> {
                    retryStarted.countDown();
                    if (originalFirst)
                        assertThat(releaseLast.await(10, TimeUnit.SECONDS)).isTrue();
                    throw RemoteCallException.error("account", 400, "ACC_MANAGER_NAME_INVALID");
                });

        try (var executor = Executors.newFixedThreadPool(2)) {
            var original = executor.submit(() -> issue(1));
            assertThat(originalStarted.await(10, TimeUnit.SECONDS)).isTrue();
            var retry = executor.submit(() -> issue(2));
            try {
                (originalFirst ? original : retry)
                        .get(10, TimeUnit.SECONDS)
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("TNT_MANAGER_NAME_REJECTED"));
                assertThat(issuanceResults()).containsExactlyInAnyOrder("UNKNOWN", "REJECTED");
                mvc.perform(get(BASE + "/001").with(fromGateway().user(UserRole.CENTRAL_MASTER, "central")))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.masterIssuanceStatus").value("UNKNOWN"))
                        .andExpect(jsonPath("$.data.version").value(3))
                        .andExpect(jsonPath("$.data.availableActions", hasItem("RECHECK_MASTER_ISSUANCE")));
            } finally {
                releaseLast.countDown();
            }
            (originalFirst ? retry : original)
                    .get(10, TimeUnit.SECONDS)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("TNT_MANAGER_NAME_REJECTED"));
        }
        assertThat(issuanceResults()).containsExactly("REJECTED", "REJECTED");
        mvc.perform(get(BASE + "/001").with(fromGateway().user(UserRole.CENTRAL_MASTER, "central")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.masterIssuanceStatus").value("NOT_ISSUED"))
                .andExpect(jsonPath("$.data.version").value(4))
                .andExpect(jsonPath("$.data.availableActions", hasItem("ISSUE_MASTER")))
                .andExpect(jsonPath("$.data.availableActions", not(hasItem("RECHECK_MASTER_ISSUANCE"))));
    }

    @Test
    @DisplayName("F-TNT-16 최초 발급 응답이 유실되면 재확인이 거절돼도 미확인 상태를 유지한다")
    void rejectedRetryAfterLostResponse() throws Exception {
        register("one", FORM).andExpect(status().isCreated());
        jdbc.sql("UPDATE infrastructure_job SET status='COMPLETED',checked_at=now()")
                .update();
        jdbc.sql("UPDATE tenant SET deployment_status='COMPLETED'").update();
        when(account.issue(any()))
                .thenThrow(RemoteCallException.noResponse("account", new java.io.IOException()))
                .thenThrow(RemoteCallException.error("account", 400, "ACC_MANAGER_NAME_INVALID"));
        issue(1).andExpect(status().isOk()).andExpect(jsonPath("$.data.result").value("UNKNOWN"));
        issue(2).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("TNT_MANAGER_NAME_REJECTED"));
        assertThat(issuanceResults()).containsExactly("UNKNOWN", "REJECTED");
        mvc.perform(get(BASE + "/001").with(fromGateway().user(UserRole.CENTRAL_MASTER, "central")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.masterIssuanceStatus").value("UNKNOWN"))
                .andExpect(jsonPath("$.data.availableActions", hasItem("RECHECK_MASTER_ISSUANCE")));
    }

    private List<String> issuanceResults() {
        // 작업 이력에는 계정 ID, 임시 비밀번호, 이름을 넣지 않는다.
        return jdbc.sql("""
                SELECT CASE WHEN after_value=jsonb_build_object('result',after_value->>'result')
                    THEN after_value->>'result' ELSE 'INVALID' END
                FROM operation_history WHERE operation_type='ISSUE' ORDER BY history_id
                """).query(String.class).list();
    }

    @Test
    @DisplayName("F-TNT-16 발급 거절과 재시도 성공을 각 작업에 기록하고 자격 정보는 제외한다")
    void masterHistory() throws Exception {
        register("one", FORM).andExpect(status().isCreated());
        jdbc.sql("UPDATE infrastructure_job SET status='COMPLETED',checked_at=now()")
                .update();
        jdbc.sql("UPDATE tenant SET deployment_status='COMPLETED'").update();
        when(account.issue(any()))
                .thenThrow(com.moduta.common.core.error.RemoteCallException.error(
                        "account", 400, "ACC_MANAGER_NAME_INVALID"))
                .thenReturn(com.moduta.common.core.response.ApiResponse.of(
                        new com.moduta.tenant.infra.client.MasterClient.Result(
                                "ISSUED",
                                "member",
                                "tnt_001_master",
                                UUID.randomUUID().toString(),
                                Instant.now().plusSeconds(600))));
        issue(1).andExpect(status().isBadRequest());
        issue(3).andExpect(status().isOk()).andExpect(jsonPath("$.data.result").value("CREATED"));
        assertThat(issuanceResults()).containsExactly("REJECTED", "CREATED");
    }

    private org.springframework.test.web.servlet.ResultActions issue(long version) throws Exception {
        return mvc.perform(post(BASE + "/001/master-issuances")
                .with(fromGateway().user(UserRole.CENTRAL_MASTER, "central"))
                .contentType("application/json")
                .content("""
 {"expectedVersion":%s,"managerName":"담당자"}
 """.formatted(version)));
    }

    @Test
    @DisplayName("F-TNT-01 재가입은 과거 기록 집합을 정확히 확인하고 새 번호로 등록한다")
    void rejoin() throws Exception {
        register("first", FORM).andExpect(status().isCreated());
        jdbc.sql(
                        "UPDATE tenant SET operation_status='ENDED',status_reason='종료',status_actor_role='CENTRAL_MASTER',termination_type='NORMAL',ended_at=now() WHERE tenant_id='001'")
                .update();
        register("blocked", FORM)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TNT_DUPLICATE_TENANT"));
        jdbc.sql("UPDATE tenant SET cleanup_completed_at=now() WHERE tenant_id='001'")
                .update();
        register("unconfirmed", FORM)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TNT_PAST_RECORD_CONFIRM_REQUIRED"));
        String confirmed = FORM.strip().substring(0, FORM.strip().length() - 1) + """
 ,"confirmedPastTenantIds":["001"]}
 """;
        register("confirmed", confirmed)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.tenantId").value("002"));
        assertThat(jdbc.sql("SELECT operation_status FROM tenant WHERE tenant_id='001'")
                        .query(String.class)
                        .single())
                .isEqualTo("ENDED");
    }
}
