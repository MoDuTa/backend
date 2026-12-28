package com.moduta.policy;

import static com.moduta.common.web.testing.TrustedRequests.*;
import static com.moduta.policy.domain.PolicyError.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.consent.*;
import com.moduta.policy.application.terms.TermsChanges;
import com.moduta.policy.infra.client.TenantClient;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClientException;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-05 플랫폼 약관과 F-POL-04·09 제시 목록 및 필수 동의 */
@IntegrationTest
@SpringBootTest(properties = {"spring.data.redis.connect-timeout=3s", "spring.data.redis.timeout=3s"})
@AutoConfigureMockMvc
class TermsConsentIntegrationTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    TermsChanges terms;

    @Autowired
    PresentConsent present;

    @Autowired
    RecordConsent consent;

    @MockitoSpyBean
    JdbcClient jdbc;

    @MockitoBean
    TenantClient tenant;

    @Test
    @DisplayName("F-POL-05 변경 추가에서 예약 원문의 일부 삭제·교체·앞쪽 삽입과 빈 추가를 거절한다")
    void appendOnly() {
        var base = start();
        var at = Instant.now().plus(Duration.ofDays(15));
        var id = reserve(base, 1, at, "원문 + B + C");
        for (var body : List.of("원문 + B", "원문 + B + D", "앞 원문 + B + C", "원문 + B + C", "원문 + B + C \n\t")) {
            var request = new TermsChanges.Command("ADD", base, 2L, id, at, "GENERAL", body, "조항 추가", List.of());
            for (boolean save : List.of(false, true)) {
                assertThatThrownBy(() -> terms.execute(request, "admin", save))
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> assertThat(e.getErrorCode()).isEqualTo(POL_INVALID_INPUT));
            }
        }
        assertThat(jdbc.sql("SELECT body FROM document_version WHERE reservation_id=? AND cancelled_at IS NULL")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo("원문 + B + C");
        assertThat(jdbc.sql("SELECT action FROM notice_dispatch")
                        .query(String.class)
                        .list())
                .containsExactly("PUBLISH");
        var append = new TermsChanges.Command("ADD", base, 2L, id, at, "GENERAL", "원문 + B + C + D", "D 추가", List.of());
        assertThat(terms.execute(append, "admin", false)).containsEntry("isSavable", true);
        terms.execute(append, "admin", true);
        assertThat(jdbc.sql("SELECT body FROM document_version WHERE reservation_id=? AND cancelled_at IS NULL")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo("원문 + B + C + D");
        var replacement =
                new TermsChanges.Command("REPLACE", base, 3L, id, at, "GENERAL", "원문 + B", "C와 D 삭제", List.of());
        assertThat(terms.execute(replacement, "admin", false)).containsEntry("isSavable", true);
        terms.execute(replacement, "admin", true);
        assertThat(jdbc.sql("SELECT body FROM document_version WHERE reservation_id=? AND cancelled_at IS NULL")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo("원문 + B");
    }

    @Test
    @DisplayName("F-POL-01·06 마지막 쪽과 빈 목록에도 적용한 쪽 크기를 반환한다")
    void appliedPageSize() throws Exception {
        start();
        mvc.perform(get("/policy/documents?documentType=TERMS").with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.page.size").value(20));
        mvc.perform(get("/central/policy/terms-versions?status=PLANNED&size=7")
                        .with(fromGateway().user(UserRole.CENTRAL_GENERAL, "reader")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.page.size").value(7));
    }

    @Test
    @DisplayName("F-POL-01 Tenant 응답을 읽지 못하면 문서를 공개하지 않고 상태 확인 실패를 반환한다")
    void unreadableStatus() throws Exception {
        redis.delete(KEY);
        when(tenant.status("001")).thenThrow(new RestClientException("decode"));
        mvc.perform(get("/policy/documents?documentType=LOCAL&tenantId=001").with(fromGateway()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
    }

    private void expectPresentationUnavailable() throws Exception {
        mvc.perform(post("/policy/signup-presentations")
                        .with(fromGateway())
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(new PresentConsent.Flow("PHONE", "flow"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_PRESENTATION_UNAVAILABLE"));
        assertThat(jdbc.sql("SELECT count(*) FROM presentation")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-POL-04 활성 지자체 응답을 읽지 못해도 제시 목록 발급 실패로 응답한다")
    void unreadableSelection() throws Exception {
        when(tenant.active()).thenThrow(new RestClientException("decode"));
        expectPresentationUnavailable();
    }

    @Test
    @DisplayName("F-POL-04 제시 항목 저장 실패 시 제시 목록까지 롤백하고 503을 반환한다")
    void unavailablePresentation() throws Exception {
        start();
        doThrow(new DataAccessResourceFailureException("offline"))
                .when(jdbc)
                .sql(startsWith("INSERT INTO presentation_item"));
        expectPresentationUnavailable();
    }

    private void expectConsentFailure(RecordConsent.Command request, int statusCode, String code) throws Exception {
        mvc.perform(post("/internal/policy/signup-consents")
                        .with(fromService(ServiceModule.ACCOUNT))
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(request)))
                .andExpect(status().is(statusCode))
                .andExpect(jsonPath("$.code").value(code));
        assertThat(jdbc.sql("SELECT count(*) FROM consent_request")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM consent_choice")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-POL-09 동의 저장 장애로 결과가 미확정이면 롤백하고 같은 요청으로 재시도할 수 있다")
    void unconfirmedConsent() throws Exception {
        var v = start();
        var list = present.execute(new PresentConsent.Flow("PHONE", "flow"));
        var request = choice(v, list.presentationId(), true);
        doThrow(new DataAccessResourceFailureException("offline"))
                .doCallRealMethod()
                .when(jdbc)
                .sql(startsWith("INSERT INTO consent_choice"));
        expectConsentFailure(request, 503, "POL_CONSENT_UNCONFIRMED");
        assertThat(consent.execute(request).status()).isEqualTo("RECORDED");
    }

    @Test
    @DisplayName("F-POL-09 선택 저장 직전에 만료되면 DB의 거절을 409로 응답하고 동의를 남기지 않는다")
    void expiredDuringInsert() throws Exception {
        var v = start();
        var list = present.execute(new PresentConsent.Flow("PHONE", "flow"));
        doAnswer(invocation -> {
                    jdbc.sql(
                                    "UPDATE presentation SET presented_at=now()-interval '1 hour',expires_at=now()-interval '30 minutes'")
                            .update();
                    return invocation.callRealMethod();
                })
                .when(jdbc)
                .sql(startsWith("INSERT INTO consent_choice"));
        expectConsentFailure(choice(v, list.presentationId(), true), 409, "POL_PRESENTATION_EXPIRED");
    }

    @Test
    @DisplayName("F-POL-09 만료와 SQL 상태가 같은 다른 제약 위반은 결과 미확정으로 응답한다")
    void unconfirmedOnCommitFailure() throws Exception {
        var version = start();
        var list = present.execute(new PresentConsent.Flow("PHONE", "flow"));
        // 선택을 한 건도 저장하지 않아 커밋 시 완전성 제약(trg_complete)이 거절하게 한다.
        doAnswer(invocation -> jdbc.sql("/* incomplete */ " + invocation.getArgument(0, String.class) + " AND FALSE"))
                .when(jdbc)
                .sql(startsWith("INSERT INTO consent_choice"));
        expectConsentFailure(choice(version, list.presentationId(), true), 503, "POL_CONSENT_UNCONFIRMED");
    }

    @Test
    @DisplayName("F-POL-05 예약 원문 뒤에 덧붙여도 시행 직전 원문으로 되돌리는 추가는 거절한다")
    void rejectAppendRevertingToCurrent() {
        var base = start();
        var at = Instant.now().plus(Duration.ofDays(15));
        var id = reserve(base, 1, at, "원");
        var request = new TermsChanges.Command("ADD", base, 2L, id, at, "GENERAL", "원문", "문자 추가", List.of());
        for (boolean save : List.of(false, true)) {
            assertThatThrownBy(() -> terms.execute(request, "admin", save))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(POL_INVALID_INPUT));
        }
    }

    private TermsChanges.Command initial() {
        return new TermsChanges.Command("REGISTER", null, null, null, null, null, "원문", "첫 약관", List.of());
    }

    private String start() {
        terms.execute(initial(), "admin", true);
        when(tenant.active()).thenReturn(ApiResponse.of(new TenantClient.Selection(0, List.of(), Instant.now())));
        return jdbc.sql("SELECT version_id FROM current_document")
                .query(String.class)
                .single();
    }

    @Test
    @DisplayName("F-POL-05 최초 등록은 즉시 시행하고 오직 감사 기록만 남기며 기준이 바뀐 저장은 거절한다")
    void first() {
        assertThat(terms.execute(initial(), "admin", false)).containsEntry("isImmediate", true);
        start();
        assertThat(jdbc.sql("SELECT event_type FROM outbox_event")
                        .query(String.class)
                        .single())
                .isEqualTo("EV-POL-02");
        assertThatThrownBy(() -> terms.execute(initial(), "admin", true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_BASE_CHANGED));
    }

    @Test
    @DisplayName("F-POL-05 불리한 변경은 30일 전에 고지하고 뒤 예약은 직접 확인해야 한다")
    void schedule() {
        var version = start();
        var now = Instant.now();
        var tooSoon = new TermsChanges.Command(
                "REGISTER", version, 1L, null, now.plus(Duration.ofDays(29)), "ADVERSE", "변경", "일부 변경", List.of());
        assertThat(terms.execute(tooSoon, "admin", false)).containsEntry("isSavable", false);
        assertThatThrownBy(() -> terms.execute(tooSoon, "admin", true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_SCHEDULE_INVALID));
        var next = new TermsChanges.Command(
                "REGISTER", version, 1L, null, now.plus(Duration.ofDays(35)), "ADVERSE", "변경", "일부 변경", List.of());
        terms.execute(next, "admin", true);
        var before = new TermsChanges.Command(
                "REGISTER", version, 2L, null, now.plus(Duration.ofDays(9)), "GENERAL", "먼저", "먼저 변경", List.of());
        assertThat(terms.execute(before, "admin", false)).containsEntry("isSavable", false);
        assertThatThrownBy(() -> terms.execute(before, "admin", true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_REVIEW_INCOMPLETE));
        assertThat(jdbc.sql("SELECT count(*) FROM notice_dispatch")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-POL-04 활성 목록이 불완전하거나 현재 정책이 없으면 일부만 제시하지 않는다")
    void missingLocal() {
        start();
        when(tenant.active())
                .thenReturn(ApiResponse.of(new TenantClient.Selection(1, List.of(), Instant.now())))
                .thenReturn(ApiResponse.of(
                        new TenantClient.Selection(1, List.of(new TenantClient.Local("001", "서울")), Instant.now())));
        for (int i = 0; i < 2; i++)
            assertThatThrownBy(() -> present.execute(new PresentConsent.Flow("PHONE", "flow")))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(POL_PRESENTATION_UNAVAILABLE));
        assertThat(jdbc.sql("SELECT count(*) FROM presentation")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    private TermsChanges.Command register(
            String base, long last, Instant at, String body, TermsChanges.Follow... follows) {
        return new TermsChanges.Command("REGISTER", base, last, null, at, "GENERAL", body, body, List.of(follows));
    }

    private String reserve(String base, long last, Instant at, String body) {
        return json.valueToTree(terms.execute(register(base, last, at, body), "admin", true))
                .at("/results/0/reservationId")
                .asString();
    }

    @Test
    @DisplayName("F-POL-05 후속 예약을 앞당겨 직전 원문이 바뀌는 예약도 확인해야 저장한다")
    void movedFollowUp() {
        var base = start();
        var now = Instant.now();
        var a = reserve(base, 1, now.plus(Duration.ofDays(15)), "A");
        var b = reserve(base, 2, now.plus(Duration.ofDays(40)), "B");
        var move = new TermsChanges.Follow(b, "B", null, null, now.plus(Duration.ofDays(10)));
        var at = now.plus(Duration.ofDays(25));
        var request = register(base, 3, at, "C", move);
        var review = json.valueToTree(terms.execute(request, "admin", false));
        assertThat(review.get("isSavable").asBoolean()).isFalse();
        assertThat(review.at("/results/1/reservationId").asString()).isEqualTo(a);
        assertThat(review.at("/results/1/needsConfirmation").asBoolean()).isTrue();
        assertThatThrownBy(() -> terms.execute(request, "admin", true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_REVIEW_INCOMPLETE));
        var confirmed = register(base, 3, at, "C", move, new TermsChanges.Follow(a, "A", null, null, null));
        assertThat(terms.execute(confirmed, "admin", true)).containsEntry("lastChangeNo", 5L);
    }

    @Test
    @DisplayName("F-POL-05 변경 추가로 예약을 전부 철회하면 검토와 저장에서 거절하고 기존 예약과 공지를 유지한다")
    void rejectWithdrawalByAdd() throws Exception {
        var base = start();
        var at = Instant.now().plus(Duration.ofDays(15));
        var id = reserve(base, 1, at, "원문 + B");
        var request = new TermsChanges.Command("ADD", base, 2L, id, at, "GENERAL", "원문", "조항 추가", List.of());
        var master = fromGateway().user(UserRole.CENTRAL_MASTER, "admin");
        for (var path : List.of("/central/policy/terms-change-reviews", "/central/policy/terms-changes")) {
            mvc.perform(post(path)
                            .with(master)
                            .header("Idempotency-Key", "withdraw-by-add")
                            .contentType("application/json")
                            .content(json.writeValueAsBytes(request)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("POL_INVALID_INPUT"));
        }
        assertThat(jdbc.sql("SELECT body FROM document_version WHERE reservation_id=? AND cancelled_at IS NULL")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo("원문 + B");
        assertThat(jdbc.sql("SELECT action FROM notice_dispatch")
                        .query(String.class)
                        .list())
                .containsExactly("PUBLISH");
        assertThat(jdbc.sql("SELECT count(*) FROM policy_change")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-POL-05 변경 추가는 조정한 일정에서 시행 직전의 원문을 기준으로 철회 여부를 판별한다")
    void rejectAddAfterReordering() {
        var base = start();
        var now = Instant.now();
        var at = now.plus(Duration.ofDays(15));
        var id = reserve(base, 1, at, "원문 + B");
        var later = reserve(base, 2, now.plus(Duration.ofDays(40)), "원문 + C");
        var move = new TermsChanges.Follow(later, "원문 + C", null, null, now.plus(Duration.ofDays(10)));
        var request = new TermsChanges.Command("ADD", base, 3L, id, at, "GENERAL", "원문 + C", "조항 추가", List.of(move));
        for (boolean save : List.of(false, true)) {
            assertThatThrownBy(() -> terms.execute(request, "admin", save))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(POL_INVALID_INPUT));
        }
        assertThat(jdbc.sql("SELECT count(*) FROM notice_dispatch")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-POL-05 기존 예약의 조항을 유지하며 추가한 변경은 같은 예약에 저장하고 공지를 교체한다")
    void keepExistingChangeOnAdd() {
        var base = start();
        var at = Instant.now().plus(Duration.ofDays(15));
        var id = reserve(base, 1, at, "원문 + B");
        var request = new TermsChanges.Command("ADD", base, 2L, id, at, "GENERAL", "원문 + B + C", "C 추가", List.of());
        assertThat(terms.execute(request, "admin", false)).containsEntry("isSavable", true);
        var result = json.valueToTree(terms.execute(request, "admin", true)).at("/results/0");
        assertThat(result.get("reservationId").asString()).isEqualTo(id);
        assertThat(result.get("outcome").asString()).isEqualTo("REPLACED");
        assertThat(result.get("noticeAction").asString()).isEqualTo("REPLACE");
        assertThat(jdbc.sql("SELECT body FROM document_version WHERE reservation_id=? AND cancelled_at IS NULL")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo("원문 + B + C");
    }

    @Test
    @DisplayName("F-POL-05 직전 원문으로 되돌린 교체는 고지 기간 없이 철회하고 기존 공지만 제거한다")
    void withdrawReplacement() {
        var base = start();
        var id = reserve(base, 1, Instant.now().plus(Duration.ofDays(20)), "B");
        var request = new TermsChanges.Command(
                "REPLACE", base, 2L, id, Instant.now().plusSeconds(60), "GENERAL", "원문", "철회", List.of());
        assertThat(terms.execute(request, "admin", false)).containsEntry("isSavable", true);
        var result = json.valueToTree(terms.execute(request, "admin", true)).at("/results/0");
        assertThat(result.get("outcome").asString()).isEqualTo("CANCELLED");
        assertThat(result.get("noticeAction").asString()).isEqualTo("REMOVE");
        assertThat(jdbc.sql("SELECT action FROM notice_dispatch ORDER BY change_no")
                        .query(String.class)
                        .list())
                .containsExactly("PUBLISH", "REMOVE");
        assertThat(jdbc.sql("SELECT count(*) FROM document_version")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-POL-06 취소된 약관의 목록과 상세는 동일한 마지막 변경 순서를 반환한다")
    void cancelledOrder() throws Exception {
        var base = start();
        var id = reserve(base, 1, Instant.now().plus(Duration.ofDays(20)), "B");
        var version = jdbc.sql("SELECT version_id FROM document_version WHERE reservation_id=?")
                .param(id)
                .query(String.class)
                .single();
        terms.execute(
                new TermsChanges.Command("CANCEL", base, 2L, id, null, null, null, null, List.of()), "admin", true);
        var reader = fromGateway().user(UserRole.CENTRAL_GENERAL, "reader");
        mvc.perform(get("/central/policy/terms-versions")
                        .param("status", "CANCELLED")
                        .with(reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].changeNo").value(3));
        mvc.perform(get("/central/policy/terms-versions/{id}", version).with(reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changeNo").value(3));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RedisConfig {
        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redisContainer() {
            return new GenericContainer<>("redis:8.12.2-alpine").withExposedPorts(6379);
        }
    }

    @Autowired
    StringRedisTemplate redis;

    private static final String ACTIVE = """
        {"tenantId":"001","operationStatus":"ACTIVE","latestChangeNo":5,"appliedNo":3,
         "flags":{"isSelectable":true,"isMapVisible":true,"isPurchaseAllowed":true,"isRentalAllowed":true,
                  "isPolicySaveAllowed":true,"isAccountManageAllowed":true,"isAssetRegistrationAllowed":true}}
        """;

    private void localDocument() {
        jdbc.sql("INSERT INTO tenant_snapshot(tenant_id,tenant_name,info_change_no) VALUES ('001','서울',1)")
                .update();
        jdbc.sql("""
            INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,effective_at,recorded_status,change_no)
            VALUES ('local','001','LOCAL','INITIAL','지역 원문','최초',now(),'ACTIVE',1)
            """).update();
    }

    @Test
    @DisplayName("F-POL-01 Tenant가 응답하지 않아도 유효한 Redis 상태로 지역 목록과 원문을 공개한다")
    void cachedLocal() throws Exception {
        localDocument();
        redis.opsForValue().set(KEY, ACTIVE);
        when(tenant.status("001")).thenThrow(RemoteCallException.error("tenant", 503, "TNT_SOURCE_UNAVAILABLE"));
        mvc.perform(get("/policy/documents?documentType=LOCAL&tenantId=001").with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].versionId").value("local"));
        mvc.perform(get("/policy/documents/local").with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.body").value("지역 원문"));
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-POL-05 연쇄 이동으로 앞선 예약까지 영향을 받으면 빠진 원문을 표시하고 일부만 저장하지 않는다")
    void cascadingMoves() {
        var base = start();
        var now = Instant.now();
        var a = reserve(base, 1, now.plus(Duration.ofDays(12)), "A");
        var b = reserve(base, 2, now.plus(Duration.ofDays(20)), "B");
        var c = reserve(base, 3, now.plus(Duration.ofDays(40)), "C");
        var request = register(
                base,
                4,
                now.plus(Duration.ofDays(30)),
                "D",
                new TermsChanges.Follow(b, "B", null, null, now.plus(Duration.ofDays(9))),
                new TermsChanges.Follow(c, "C", null, null, now.plus(Duration.ofDays(18))));
        var review = json.valueToTree(terms.execute(request, "admin", false));
        assertThat(review.at("/conflicts/0/reservationId").asString()).isEqualTo(a);
        assertThatThrownBy(() -> terms.execute(request, "admin", true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_REVIEW_INCOMPLETE));
        assertThat(jdbc.sql("SELECT count(*) FROM notice_dispatch")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-05 교체 후 원문은 현재 약관이 아닌 변경된 시행 순서의 직전 예약과 비교한다")
    void reorderedReplacement() {
        var base = start();
        var now = Instant.now();
        var b = reserve(base, 1, now.plus(Duration.ofDays(15)), "B");
        var c = reserve(base, 2, now.plus(Duration.ofDays(40)), "C");
        var before = new TermsChanges.Follow(c, "C", null, null, now.plus(Duration.ofDays(10)));
        var at = now.plus(Duration.ofDays(20));
        var replace = new TermsChanges.Command("REPLACE", base, 3L, b, at, "GENERAL", "원문", "복원", List.of(before));
        assertThat(json.valueToTree(terms.execute(replace, "admin", false))
                        .at("/results/1/outcome")
                        .asString())
                .isEqualTo("REPLACED");
        var cancel = new TermsChanges.Command("REPLACE", base, 3L, b, at, "GENERAL", "C", "철회", List.of(before));
        assertThat(json.valueToTree(terms.execute(cancel, "admin", true))
                        .at("/results/1/outcome")
                        .asString())
                .isEqualTo("CANCELLED");
        assertThat(jdbc.sql("SELECT body FROM document_version WHERE cancelled_at IS NULL ORDER BY effective_at")
                        .query(String.class)
                        .list())
                .containsExactly("원문", "C");
    }

    @Test
    @DisplayName("F-POL-05 DB에 같은 시각으로 저장되는 두 예약은 검토 단계에서 중복을 알린다")
    void sameDatabaseInstant() {
        var base = start();
        var at = Instant.now().plus(Duration.ofDays(25)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var id = reserve(base, 1, at, "A");
        var request = register(base, 2, at.minusNanos(100), "B", new TermsChanges.Follow(id, "A", null, null, null));
        var result = json.valueToTree(terms.execute(request, "admin", false));
        assertThat(result.get("isSavable").asBoolean()).isFalse();
        assertThat(result.at("/conflicts/0/conflictType").asString()).isEqualTo("SAME_TIME_DUPLICATE");
        assertThatThrownBy(() -> terms.execute(request, "admin", true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_SCHEDULE_INVALID));
    }

    @Test
    @DisplayName("F-POL-05 변경 구분이 잘못된 교체가 철회로 우회되지 않는다")
    void invalidReplacement() {
        var base = start();
        var at = Instant.now().plus(Duration.ofDays(20));
        var id = reserve(base, 1, at, "B");
        var request = new TermsChanges.Command("REPLACE", base, 2L, id, at, "INVALID", "원문", "철회", List.of());
        assertThatThrownBy(() -> terms.execute(request, "admin", true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_INVALID_INPUT));
    }

    private static final String KEY = "tenant:status:001";

    @Test
    @DisplayName("F-POL-01 캐시 누락·손상·불일치·읽기 실패마다 Tenant를 한 번만 조회하고 둘 다 실패하면 공개하지 않는다")
    void fallback() throws Exception {
        redis.delete(KEY);
        var url = "/policy/documents?documentType=LOCAL&tenantId=001";
        when(tenant.status("001")).thenReturn(ApiResponse.of(TenantStatusFixture.current(json, "001", "ACTIVE")));
        mvc.perform(get(url).with(fromGateway())).andExpect(status().isOk());
        var invalid = List.of(
                "{",
                ACTIVE.replace("001", "002"),
                ACTIVE.replace("\"isSelectable\":true", "\"isSelectable\":false"),
                ACTIVE.replace("\"appliedNo\":3", "\"appliedNo\":7"),
                ACTIVE.replace("ACTIVE", "READY"));
        for (var raw : invalid) {
            redis.opsForValue().set(KEY, raw);
            mvc.perform(get(url).with(fromGateway())).andExpect(status().isOk());
        }
        redis.delete(KEY);
        redis.opsForList().leftPush(KEY, "not a string");
        mvc.perform(get(url).with(fromGateway())).andExpect(status().isOk());
        verify(tenant, times(invalid.size() + 2)).status("001");
        when(tenant.status("001")).thenThrow(RemoteCallException.error("tenant", 503, "TNT_SOURCE_UNAVAILABLE"));
        mvc.perform(get(url).with(fromGateway()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
        verify(tenant, times(invalid.size() + 3)).status("001");
    }

    @Test
    @DisplayName("F-POL-01 등록 대기 상태의 지역은 Redis만 확인하고 비공개로 처리한다")
    void hiddenStatus() throws Exception {
        redis.opsForValue().set(KEY, ACTIVE.replace("ACTIVE", "REGISTERED").replace("true", "false"));
        mvc.perform(get("/policy/documents?documentType=LOCAL&tenantId=001").with(fromGateway()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POL_DOCUMENT_NOT_PUBLIC"));
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-POL-06 약관 상세에서 지역 정책 접근만 감사하고 없는 버전과 동일하게 404로 응답한다")
    void wrongDocumentType() throws Exception {
        localDocument();
        var reader = fromGateway().user(UserRole.CENTRAL_GENERAL, "reader").header("X-Request-ID", "scope-check");
        for (var id : List.of("missing", "local")) {
            mvc.perform(get("/central/policy/terms-versions/{id}", id).with(reader))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("POL_VERSION_NOT_FOUND"));
        }
        var denied = json.readTree(jdbc.sql("SELECT payload::text FROM outbox_event WHERE event_type='EV-POL-02'")
                .query(String.class)
                .single());
        assertThat(denied.get("deniedReason").asString()).isEqualTo("OUT_OF_SCOPE");
        assertThat(denied.get("apiId").asString()).isEqualTo("API-POL-07");
        assertThat(denied.get("versionId").asString()).isEqualTo("local");
        assertThat(denied.get("documentType").asString()).isEqualTo("LOCAL");
        assertThat(denied.get("tenantId").asString()).isEqualTo("001");
        assertThat(jdbc.sql("SELECT tenant_id FROM outbox_event WHERE event_type='EV-POL-02'")
                        .query(String.class)
                        .single())
                .isEqualTo("001");
        assertThat(denied.get("requestId").asString()).isEqualTo("scope-check");
    }

    @Test
    @DisplayName("F-POL-01 원본이 다른 지역 상태를 반환하면 공개하지 않고 없는 지역은 비공개로 처리한다")
    void wrongSource() throws Exception {
        var url = "/policy/documents?documentType=LOCAL&tenantId=001";
        redis.delete(KEY);
        when(tenant.status("001"))
                .thenReturn(ApiResponse.of(TenantStatusFixture.current(json, "002", "ACTIVE")))
                .thenThrow(RemoteCallException.error("tenant", 404, "TNT_TENANT_NOT_FOUND"));
        mvc.perform(get(url).with(fromGateway()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
        mvc.perform(get(url).with(fromGateway()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POL_DOCUMENT_NOT_PUBLIC"));
        verify(tenant, times(2)).status("001");
    }

    private RecordConsent.Command choice(String version, String id, boolean agreed) {
        return new RecordConsent.Command(
                "PHONE",
                "flow",
                id,
                "request",
                "account",
                List.of(new RecordConsent.Choice(version, "TERMS_OF_SERVICE", agreed)));
    }

    @Test
    @DisplayName("F-POL-09 최초 필수 거절, 같은 신청의 재조회와 입력 충돌을 구별한다")
    void replay() {
        String v = start();
        var list = present.execute(new PresentConsent.Flow("PHONE", "flow"));
        assertThat(list.documents()).hasSize(1);
        assertThat(list.expiresAt()).isEqualTo(list.presentedAt().plusSeconds(1800));
        var no = choice(v, list.presentationId(), false);
        var yes = choice(v, list.presentationId(), true);
        assertThatThrownBy(() -> consent.execute(no))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_REQUIRED_NOT_AGREED));
        var approved = consent.execute(yes);
        jdbc.sql("UPDATE presentation SET presented_at=now()-interval '1 hour',expires_at=now()-interval '30 minutes'")
                .update();
        assertThat(consent.execute(yes)).isEqualTo(approved);
        assertThatThrownBy(() -> consent.execute(no))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_CONSENT_INPUT_CONFLICT));
    }

    @Test
    @DisplayName("F-POL-01·05·06 공개 문서에 관리자 정보를 노출하지 않고 중앙 일반 관리자는 약관을 조회만 한다")
    void documentScopes() throws Exception {
        String version = start();
        mvc.perform(get("/policy/documents/{id}", version).with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.body").value("원문"))
                .andExpect(jsonPath("$.data.registeredBy").doesNotExist())
                .andExpect(jsonPath("$.data.changeNo").doesNotExist());
        var reader = fromGateway().user(UserRole.CENTRAL_GENERAL, "reader");
        mvc.perform(get("/central/policy/terms-versions/{id}", version).with(reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.registeredBy").value("admin"));
        mvc.perform(post("/central/policy/terms-changes")
                        .with(reader)
                        .header("Idempotency-Key", "unauthorized-change")
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(initial())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("POL_FORBIDDEN"));
        var denied = json.readTree(jdbc.sql(
                        "SELECT payload::text FROM outbox_event WHERE event_type='EV-POL-02' AND payload->>'auditType'='ACCESS_DENIED'")
                .query(String.class)
                .single());
        assertThat(denied.get("actorId").asString()).isEqualTo("reader");
        assertThat(jdbc.sql("SELECT count(tenant_id) FROM outbox_event WHERE event_type='EV-POL-02'")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(denied.get("actorRole").asString()).isEqualTo("CENTRAL_GENERAL");
        assertThat(denied.get("apiId").asString()).isEqualTo("API-POL-09");
        assertThat(denied.get("deniedReason").asString()).isEqualTo("ROLE_NOT_ALLOWED");
        assertThat(denied.get("requestId").asString()).isNotBlank();
        assertThat(jdbc.sql("SELECT count(*) FROM policy_change WHERE actor_id='reader'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-POL-04·09 소셜 가입은 제시 목록 발급과 동의 저장, DB 제약에서 모두 거절한다")
    void rejectSocialSignup() throws Exception {
        String version = start();
        mvc.perform(post("/policy/signup-presentations")
                        .with(fromGateway())
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(new PresentConsent.Flow("SOCIAL", "flow"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POL_INVALID_INPUT"));
        var list = present.execute(new PresentConsent.Flow("PHONE", "flow"));
        var invalid = new RecordConsent.Command(
                "SOCIAL",
                "flow",
                list.presentationId(),
                "req",
                "account",
                List.of(new RecordConsent.Choice(version, "TERMS_OF_SERVICE", true)));
        assertThatThrownBy(() -> consent.execute(invalid))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_INVALID_INPUT));
        assertThatThrownBy(() -> jdbc.sql("UPDATE presentation SET flow_type='SOCIAL' WHERE presentation_id=?")
                        .param(list.presentationId())
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_presentation_flow_type");
    }

    @Test
    @DisplayName("F-POL-09 제시하지 않은 버전과 누락된 문서는 저장하지 않고 이관 첫 로그인 동의는 한 번만 기록한다")
    void firstLoginConsent() throws Exception {
        String version = start();
        var list = present.execute(new PresentConsent.Flow("FIRST_LOGIN", "flow"));
        var selected = new RecordConsent.Choice(version, "TERMS_OF_SERVICE", true);
        var wrong = new RecordConsent.Choice("other-version", "TERMS_OF_SERVICE", true);
        for (var choices : List.of(List.of(wrong), List.<RecordConsent.Choice>of(), List.of(selected, selected))) {
            var invalid = new RecordConsent.Command(
                    "FIRST_LOGIN", "flow", list.presentationId(), "request", "account", choices);
            assertThatThrownBy(() -> consent.execute(invalid))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(POL_PRESENTATION_MISMATCH));
        }
        var request = new RecordConsent.Command(
                "FIRST_LOGIN", "flow", list.presentationId(), "request", "account", List.of(selected));
        String path = "/internal/policy/signup-consents";
        var body = json.writeValueAsBytes(request);
        mvc.perform(post(path)
                        .with(fromService(ServiceModule.TENANT))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isForbidden());
        assertThat(jdbc.sql("SELECT count(*) FROM consent_request")
                        .query(Integer.class)
                        .single())
                .isZero();
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(path)
                            .with(fromService(ServiceModule.ACCOUNT))
                            .contentType("application/json")
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("RECORDED"))
                    .andExpect(jsonPath("$.data.signupRequestId").value("request"));
        }
        assertThat(jdbc.sql("SELECT version_id FROM consent_choice WHERE signup_request_id='request' AND is_agreed")
                        .query(String.class)
                        .list())
                .containsExactly(version);
    }
}
