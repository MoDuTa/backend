package com.moduta.policy;

import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.notice.RetryNotices;
import com.moduta.policy.application.operating.ReconcileTenantClosures;
import com.moduta.policy.application.operatingquery.ReadOperatingSnapshot;
import com.moduta.policy.infra.client.TenantClient;
import com.moduta.policy.infra.client.TenantStatusCache;
import com.moduta.policy.infra.event.consume.TenantStatusChangedHandler;
import com.moduta.policy.infra.scheduler.NoticeRetryScheduler;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-16 지자체 변경 반영과 정기 대조. 공개 이력과 사본, 취소 통지를 함께 대조한다. */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
class TenantClosureIntegrationTest {
    private static final String LIST = "/policy/documents?documentType=LOCAL&tenantId=001";
    private static final String DETAIL = "/policy/documents/equal";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    MockMvc mvc;

    @Autowired
    TenantStatusChangedHandler handler;

    @Autowired
    ReconcileTenantClosures daily;

    @Autowired
    ReadOperatingSnapshot snapshot;

    @MockitoBean
    TenantClient tenant;

    @MockitoBean
    TenantStatusCache cache;

    @MockitoSpyBean
    Outbox outbox;

    private OffsetDateTime end;

    @BeforeEach
    void setUp() {
        end = jdbc.sql("SELECT date_trunc('second',now())-interval '5 minutes'")
                .query(OffsetDateTime.class)
                .single();
        jdbc.sql("""
                INSERT INTO tenant_snapshot(tenant_id,tenant_name,info_change_no,latest_no,applied_no)
                VALUES ('001','가람시',1,3,3),('002','가람시',1,3,3)
                """).update();
        jdbc.sql("""
                INSERT INTO reservation_scope(reservation_id,tenant_id)
                VALUES ('r1','001'),('r2','001'),('r3','001'),('r4','001'),('r5','002'),('r6',null)
                """).update();
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                    reservation_id,effective_at,recorded_status,change_no)
                VALUES ('before','001','LOCAL','GENERAL','종료 전','전','r1',?,'PAST',1),
                       ('equal','001','LOCAL','GENERAL','동시','동시','r2',?,'PAST',2),
                       ('after','001','LOCAL','GENERAL','종료 후','후','r3',?,'ACTIVE',3),
                       ('future','001','LOCAL','GENERAL','예정','예정','r4',?,'PLANNED',4),
                       ('other','002','LOCAL','GENERAL','다른 지역','타','r5',?,'PLANNED',1),
                       ('terms',null,'TERMS','GENERAL','약관','약관','r6',?,'PLANNED',1)
                """)
                .params(end.minusSeconds(1), end, end.plusSeconds(1), end.plusDays(1), end.plusDays(1), end.plusDays(1))
                .update();
        jdbc.sql("""
                INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action)
                SELECT 'c-'||version_id,tenant_id,version_id,change_no,'REGISTER'
                FROM document_version ORDER BY tenant_id,change_no
                """).update();
        jdbc.sql("""
                INSERT INTO operating_rule(tenant_id,version_id,refund_days,refund_type)
                SELECT tenant_id,version_id,7,'NONE' FROM document_version WHERE tenant_id IS NOT NULL
                """).update();
        jdbc.sql("""
                INSERT INTO pass_product(tenant_id,version_id,product_code,product_name,product_type,
                  price,ride_minutes,validity_days,sale_status)
                VALUES ('001','equal','DAY','일일권','DAY',1000,60,1,'SELLING')
                """).update();
    }

    @Test
    @DisplayName("F-POL-16 E1 중복·동시 확정은 실제 종료 시각부터 시행 순으로 한 번만 취소하고 다른 관할과 상품 원본을 보존한다")
    void concurrent() throws Exception {
        var event = event(applied(6, "ENDED"));
        var calls = ConcurrentCalls.together(
                () -> {
                    handler.handle(event);
                    return true;
                },
                () -> {
                    handler.handle(event(applied(6, "ENDED")));
                    return true;
                });
        assertThat(calls).allSatisfy(c -> assertThat(c.error()).isNull());
        handler.handle(event);
        handler.handle(event(applied(4, "PAUSED")));
        assertClosed();
        assertThat(
                        count(
                                "SELECT count(*) FROM document_version WHERE cancelled_at IS NULL AND version_id IN ('before','other','terms')"))
                .isEqualTo(3);
        assertThat(count("SELECT count(*) FROM pass_product WHERE version_id='equal' AND price=1000"))
                .isOne();
        assertThat(count("SELECT count(*) FROM outbox_event")).isEqualTo(6);
        assertThat(count("""
                SELECT count(*) FROM outbox_event WHERE event_type='EV-POL-03' AND message_key='001'
                  AND tenant_id='001' AND payload->>'changeAction'='TERMINATE'
                  AND (payload->>'endedAt')::timestamptz=(SELECT ended_at FROM tenant_snapshot WHERE tenant_id='001')
                """)).isEqualTo(3);
        assertThat(count("""
                SELECT count(*) FROM outbox_event o JOIN notice_dispatch d ON o.payload->>'versionId'=d.version_id
                  AND o.payload->>'reservationId'=d.reservation_id AND (o.payload->>'changeNo')::bigint=d.change_no
                WHERE o.event_type='EV-POL-04' AND o.payload->>'noticeAction'='REMOVE'
                  AND o.payload->>'removeReason'='TENANT_ENDED' AND d.tenant_id='001' AND d.action='REMOVE'
                """)).isEqualTo(3);
        assertPublic();
        verifyNoInteractions(tenant);
    }

    private void assertClosed() {
        assertThat(jdbc.sql("""
                SELECT version_id FROM policy_change WHERE tenant_id='001' AND action='TERMINATE' ORDER BY change_no
                """).query(String.class).list()).containsExactly("equal", "after", "future");
        assertThat(jdbc.sql("""
                SELECT ended_at FROM tenant_snapshot WHERE tenant_id='001' AND reconciled_at IS NOT NULL
                  AND NOT is_end_pending AND NOT is_import_open AND applied_no=6
                """).query(OffsetDateTime.class).single()).isEqualTo(end);
        var copy = snapshot.execute("001");
        assertThat(copy.at("/currentVersion/versionId").asString()).isEqualTo("before");
        assertThat(copy.path("plannedVersions").size()).isZero();
        assertThat(copy.path("lastChangeNo").asInt()).isEqualTo(7);
    }

    private void assertPublic() throws Exception {
        mvc.perform(get(LIST).with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].versionId").value("before"))
                .andExpect(jsonPath("$.data[0].isCurrent").value(true));
        mvc.perform(get(DETAIL).with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.currentVersionId").value("before"))
                .andExpect(jsonPath("$.data.body").value(nullValue()))
                .andExpect(jsonPath("$.data.products").value(nullValue()));
    }

    @Test
    @DisplayName("F-POL-16 예정 등록·교체·취소와 뒤늦은 준비·운영 중지 확정은 별도로 비교하고 예약을 유지한다")
    void schedules() {
        handler.handle(event(schedule("SCHEDULE", 5, end.plusDays(2))));
        handler.handle(event(applied(4, "READY")));
        assertThat(
                        count(
                                "SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND latest_no=5 AND applied_no=4 AND is_import_open AND scheduled_end_at IS NOT NULL"))
                .isOne();
        handler.handle(event(schedule("REPLACE", 6, end.plusDays(3))));
        handler.handle(event(schedule("SCHEDULE", 5, end.plusDays(2))));
        assertThat(jdbc.sql("SELECT scheduled_end_at FROM tenant_snapshot WHERE tenant_id='001'")
                        .query(OffsetDateTime.class)
                        .single())
                .isEqualTo(end.plusDays(3));
        var cancel = applied(4, "READY")
                .put("changeType", "CANCEL")
                .put("changeNo", 7)
                .put("closedReservationNo", 6);
        handler.handle(event(cancel));
        handler.handle(event(applied(8, "PAUSED")));
        handler.handle(event(schedule("REPLACE", 6, end.plusDays(3))));
        assertThat(count("""
                SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND latest_no=8 AND applied_no=8
                  AND scheduled_end_at IS NULL AND ended_at IS NULL AND NOT is_import_open
                """)).isOne();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-POL-16 E1 최신 변경 번호가 더 커도 빠진 실제 적용을 반영한다")
    void lateApply() {
        jdbc.sql("UPDATE tenant_snapshot SET latest_no=7 WHERE tenant_id='001'").update();
        handler.handle(event(applied(6, "ENDED")));
        assertClosed();
        assertThat(count("SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND latest_no=7"))
                .isOne();
    }

    @Test
    @DisplayName("F-POL-01 A1·F-POL-16 Redis만 종료를 알 때 첫 상세 응답부터 취소하고 원문을 가린다")
    void detailFirst() throws Exception {
        when(cache.read("001")).thenReturn(Optional.of(TenantStatus.ENDED));
        when(tenant.status("001")).thenReturn(ended("001"));
        mvc.perform(get(DETAIL).with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.currentVersionId").value("before"))
                .andExpect(jsonPath("$.data.body").value(nullValue()));
        assertPublic();
        assertClosed();
        verify(tenant).status("001");
    }

    @Test
    @DisplayName("F-POL-01·16 종료 예정 경과 뒤에는 이전 활성 캐시로 공개하지 않고 목록 첫 요청에서 대조한다")
    void due() throws Exception {
        handler.handle(event(schedule("SCHEDULE", 5, end)));
        when(cache.read("001")).thenReturn(Optional.of(TenantStatus.ACTIVE));
        when(tenant.status("001")).thenReturn(ended("001"));
        assertPublic();
        assertClosed();
        verify(tenant).status("001");
    }

    @Test
    @DisplayName("F-POL-16 종료 예정이 취소됐으면 예약은 살아 있고 다음 조회는 캐시를 사용한다")
    void revoked() throws Exception {
        handler.handle(event(schedule("SCHEDULE", 5, end)));
        when(cache.read("001")).thenReturn(Optional.of(TenantStatus.ACTIVE));
        when(tenant.status("001"))
                .thenReturn(ApiResponse.of(new TenantClient.Status(
                        "001",
                        "ACTIVE",
                        flags("ACTIVE"),
                        null,
                        end.toInstant(),
                        6L,
                        4L,
                        end.minusDays(3).toInstant(),
                        null)));
        for (int i = 0; i < 2; i++)
            mvc.perform(get(LIST).with(fromGateway()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(4));
        verify(tenant).status("001");
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"endedAt", "appliedNo", "changeNo", "appliedAt"})
    @DisplayName("F-POL-16 E3 종료 통지의 시각·번호 누락은 이벤트 커밋 뒤 즉시 원본으로 복구한다")
    void incomplete(String field) {
        var missing = applied(6, "ENDED");
        missing.remove(field);
        when(tenant.status("001")).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(count("SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND is_end_pending"))
                    .isOne();
            return ended("001");
        });
        handler.handle(event(missing));
        assertClosed();
    }

    @Test
    @DisplayName("F-POL-16 E2·E3 및 F-POL-01 E2 시각 누락과 원본 장애에는 공개를 보류하고 목록에서 빠진 번호도 일일 대조한다")
    void pending() throws Exception {
        when(tenant.status("001"))
                .thenReturn(ApiResponse.of(new TenantClient.Status(
                        "001", "ENDED", flags("ENDED"), null, end.toInstant(), 6L, 6L, end.toInstant(), null)))
                .thenThrow(RemoteCallException.noResponse("tenant", null))
                .thenReturn(ended("001"));
        mvc.perform(get(LIST).with(fromGateway()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
        when(cache.read("001")).thenReturn(Optional.of(TenantStatus.ACTIVE));
        mvc.perform(get(DETAIL).with(fromGateway())).andExpect(status().isServiceUnavailable());
        assertThat(
                        count(
                                "SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND is_end_pending AND ended_at IS NULL"))
                .isOne();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
        when(tenant.directory())
                .thenReturn(ApiResponse.of(new TenantClient.Directory(
                        2, List.of(new TenantClient.Entry("002", "가람시", 1)), end.toInstant())));
        when(tenant.status("002")).thenThrow(RemoteCallException.noResponse("tenant", null));
        daily.execute(ReconcileTenantClosures.Scope.DAILY);
        assertClosed();
        assertPublic();
    }

    @Test
    @DisplayName("F-POL-16 E2 일일 대조는 실패한 지자체를 유지하고 목록에만 있는 번호와 기존 번호를 각각 확인한다")
    void dailyRecovery() {
        when(tenant.directory())
                .thenReturn(ApiResponse.of(new TenantClient.Directory(
                        1, List.of(new TenantClient.Entry("003", "가람시", 1)), end.toInstant())));
        when(tenant.status("001")).thenThrow(RemoteCallException.noResponse("tenant", null));
        when(tenant.status("002")).thenReturn(ended("002"));
        when(tenant.status("003")).thenReturn(ended("003"));
        daily.execute(ReconcileTenantClosures.Scope.DAILY);
        daily.execute(ReconcileTenantClosures.Scope.DAILY);
        verify(tenant).status("003");
        verify(tenant).status("002");
        assertThat(count("SELECT count(*) FROM tenant_snapshot WHERE reconciled_at IS NOT NULL"))
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM document_version WHERE cancelled_at IS NOT NULL AND tenant_id='002'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM document_version WHERE cancelled_at IS NOT NULL AND tenant_id='001'"))
                .isZero();
    }

    @Test
    @DisplayName("F-POL-16·11 최초 버전 없이 일반 이력만 있어도 이름만 갱신하고 기존 정책·상품·공지와 변경 순서를 유지한다")
    void preserveExistingHistory() {
        jdbc.sql("""
                INSERT INTO notice_dispatch(change_id,tenant_id,reservation_id,version_id,change_no,action,first_requested_at,next_attempt_at)
                VALUES ('c-future','001','r4','future',4,'PUBLISH',now(),now()+interval '1 minute')
                """).update();
        when(tenant.directory())
                .thenReturn(ApiResponse.of(new TenantClient.Directory(
                        1, List.of(new TenantClient.Entry("001", "새가람시", 4)), end.toInstant())));
        for (String id : List.of("001", "002")) {
            when(tenant.status(id))
                    .thenReturn(ApiResponse.of(new TenantClient.Status(
                            id, "READY", flags("READY"), null, end.toInstant(), 4L, 4L, end.toInstant(), null)));
        }
        daily.execute(ReconcileTenantClosures.Scope.DAILY);
        assertThat(
                        count(
                                "SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND tenant_name='새가람시' AND info_change_no=4"))
                .isOne();
        assertThat(count("SELECT count(*) FROM document_version WHERE cancelled_at IS NULL"))
                .isEqualTo(6);
        assertThat(count("SELECT count(*) FROM policy_change WHERE tenant_id='001' AND change_no BETWEEN 1 AND 4"))
                .isEqualTo(4);
        assertThat(count("SELECT count(*) FROM pass_product WHERE version_id='equal' AND price=1000"))
                .isOne();
        assertThat(
                        count(
                                "SELECT count(*) FROM notice_dispatch WHERE version_id='future' AND action='PUBLISH' AND change_no=4"))
                .isOne();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-POL-16 E3 공지 아웃박스 실패 시 원장과 취소 통지도 되돌리고 같은 이벤트로 재처리한다")
    void rollback() {
        var event = event(applied(6, "ENDED"));
        doCallRealMethod()
                .doThrow(new DataAccessResourceFailureException("공지 저장 실패"))
                .doCallRealMethod()
                .when(outbox)
                .add(any());
        assertThatThrownBy(() -> handler.handle(event)).isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
        assertThat(count("SELECT count(*) FROM processed_event")).isZero();
        assertThat(count("SELECT count(*) FROM document_version WHERE cancelled_at IS NOT NULL"))
                .isZero();
        assertThat(
                        count(
                                "SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND ended_at IS NOT NULL AND reconciled_at IS NULL"))
                .isOne();
        assertThatThrownBy(() -> snapshot.execute("001")).isInstanceOf(BusinessException.class);
        handler.handle(event);
        assertClosed();
    }

    @Test
    @DisplayName("F-POL-16 EV-TNT-02 다른 지역 봉투와 모순된 예정·적용은 폐기한다")
    void invalid() {
        assertThatThrownBy(() -> handler.handle(event(applied(6, "ENDED").put("tenantId", "002"))))
                .isInstanceOf(UnreadableEventException.class);
        assertThatThrownBy(() -> handler.handle(event(applied(6, "ENDED").put("changeType", "CANCEL"))))
                .isInstanceOf(UnreadableEventException.class);
        assertThat(count("SELECT count(*) FROM processed_event")).isZero();
    }

    @Test
    @DisplayName("F-POL-16 공개 요청이 없어도 종료 시각이 지난 지자체만 기존 1분 작업에서 대조한다")
    void noPublicRequest() {
        handler.handle(event(schedule("SCHEDULE", 5, end)));
        when(tenant.status("001")).thenReturn(ended("001"));
        daily.execute(ReconcileTenantClosures.Scope.DUE);
        daily.execute(ReconcileTenantClosures.Scope.DUE);
        verify(tenant).status("001");
        verifyNoMoreInteractions(tenant);
        assertClosed();
    }

    @ParameterizedTest
    @ValueSource(strings = {LIST, DETAIL})
    @DisplayName("F-POL-01·16 상태 응답 대기 중 다른 요청이 종료 보류를 기록하면 늦은 활성 응답으로 공개하지 않는다")
    void concurrentPending(String url) throws Exception {
        when(tenant.status("001")).thenAnswer(call -> {
            jdbc.sql("UPDATE tenant_snapshot SET applied_no=6,latest_no=6,is_end_pending=true WHERE tenant_id='001'")
                    .update();
            return ApiResponse.of(new TenantClient.Status(
                    "001",
                    "ACTIVE",
                    flags("ACTIVE"),
                    null,
                    end.toInstant(),
                    4L,
                    4L,
                    end.minusDays(1).toInstant(),
                    null));
        });
        mvc.perform(get(url).with(fromGateway()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
    }

    @Test
    @DisplayName("F-POL-16 E3 원본의 실제 적용 시각이 빠졌으면 종료 처리를 보류하고 활성 캐시를 사용하지 않는다")
    void missingAppliedAt() throws Exception {
        when(tenant.status("001"))
                .thenReturn(ApiResponse.of(new TenantClient.Status(
                        "001", "ENDED", flags("ENDED"), null, end.toInstant(), 6L, 6L, null, end.toInstant())))
                .thenReturn(ended("001"));
        mvc.perform(get(LIST).with(fromGateway())).andExpect(status().isServiceUnavailable());
        assertThat(count("SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND is_end_pending"))
                .isOne();
        when(cache.read("001")).thenReturn(Optional.of(TenantStatus.ACTIVE));
        assertPublic();
        assertClosed();
    }

    @Test
    @DisplayName("F-POL-16 E3 원본 복구 중 공지 저장 실패 후 실제 종료 기록으로 첫 상세 재조회에서 복구한다")
    void retryPublic() throws Exception {
        when(tenant.status("001")).thenReturn(ended("001"));
        doCallRealMethod()
                .doThrow(new DataAccessResourceFailureException("쓰기 실패"))
                .doCallRealMethod()
                .when(outbox)
                .add(any());
        mvc.perform(get(LIST).with(fromGateway())).andExpect(status().isServiceUnavailable());
        assertThat(count("SELECT count(*) FROM tenant_snapshot WHERE ended_at IS NOT NULL AND reconciled_at IS NULL"))
                .isOne();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
        mvc.perform(get(DETAIL).with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        verify(tenant).status("001");
        assertClosed();
    }

    @Test
    @DisplayName("F-POL-16 공지 재시도가 실패한 회차에도 종료 예정 시각이 지난 번호를 확인한다")
    void dueAfterNoticeFailure() {
        handler.handle(event(schedule("SCHEDULE", 5, end)));
        when(tenant.status("001")).thenReturn(ended("001"));
        var retry = mock(RetryNotices.class);
        when(retry.execute()).thenThrow(new DataAccessResourceFailureException("재시도 저장 실패"));
        var scheduler = new NoticeRetryScheduler(retry, daily);
        assertThatThrownBy(scheduler::run).isInstanceOf(DataAccessResourceFailureException.class);
        assertClosed();
    }

    @Test
    @DisplayName("F-POL-01 E2 대상 문서가 없어도 조회 중 종료 보류가 기록되면 공개 가능으로 답하지 않는다")
    void emptyPending() throws Exception {
        when(tenant.status("003")).thenAnswer(call -> {
            jdbc.sql("INSERT INTO tenant_snapshot(tenant_id,is_end_pending) VALUES ('003',true)")
                    .update();
            return ApiResponse.of(new TenantClient.Status(
                    "003",
                    "ACTIVE",
                    flags("ACTIVE"),
                    null,
                    end.toInstant(),
                    4L,
                    4L,
                    end.minusDays(1).toInstant(),
                    null));
        });
        mvc.perform(get("/policy/documents?documentType=LOCAL&tenantId=003").with(fromGateway()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
    }

    @Test
    @DisplayName("F-POL-16 EV-TNT-02 적용 시각과 종료 시각이 다르면 실제 종료 시각을 기준으로 취소한다")
    void eventUsesEndedAt() {
        handler.handle(
                event(applied(6, "ENDED").put("appliedAt", end.plusSeconds(2).toString())));
        assertClosed();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-POL-16 API-TNT-29 적용 시각과 종료 시각이 달라도 종료 시각부터 공개 이력을 정정한다")
    void recoveryUsesEndedAt() throws Exception {
        when(tenant.status("001"))
                .thenReturn(ApiResponse.of(new TenantClient.Status(
                        "001",
                        "ENDED",
                        flags("ENDED"),
                        null,
                        end.plusMinutes(5).toInstant(),
                        6L,
                        6L,
                        end.plusSeconds(2).toInstant(),
                        end.toInstant())));
        assertPublic();
        assertClosed();
    }

    @ParameterizedTest
    @ValueSource(strings = {"flags", "numbers", "appliedNo", "latestChangeNo"})
    @DisplayName("F-POL-01 E2 API-TNT-29 필수 판정값이나 번호가 없으면 원문을 공개하거나 사본을 바꾸지 않는다")
    void missingStatusFields(String missing) throws Exception {
        var source = new TenantClient.Status(
                "001",
                "ACTIVE",
                missing.equals("flags") ? null : flags("ACTIVE"),
                null,
                end.toInstant(),
                missing.equals("numbers") || missing.equals("latestChangeNo") ? null : 5L,
                missing.equals("numbers") || missing.equals("appliedNo") ? null : 4L,
                end.minusDays(1).toInstant(),
                null);
        when(tenant.status("001")).thenReturn(ApiResponse.of(source));
        mvc.perform(get(DETAIL).with(fromGateway()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
        assertThat(count("SELECT count(*) FROM tenant_snapshot WHERE tenant_id='001' AND latest_no=3 AND applied_no=3"))
                .isOne();
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }

    private ApiResponse<TenantClient.Status> ended(String id) {
        return ApiResponse.of(new TenantClient.Status(
                id,
                "ENDED",
                flags("ENDED"),
                null,
                end.plusMinutes(5).toInstant(),
                6L,
                6L,
                end.toInstant(),
                end.toInstant()));
    }

    private EventEnvelope event(ObjectNode p) {
        return new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, end.plusMinutes(5), "001", p);
    }

    private ObjectNode applied(int no, String status) {
        var p = json.createObjectNode()
                .put("tenantId", "001")
                .put("changeType", "APPLY")
                .put("operationStatus", status)
                .put("appliedNo", no)
                .put("changeNo", no)
                .put("previousAppliedNo", 3)
                .put("appliedAt", end.toString());
        if (status.equals("ENDED")) p.put("endedAt", end.toString()).put("terminationType", "NORMAL");
        p.set("flags", flags(status));
        return p;
    }

    private ObjectNode schedule(String type, int no, OffsetDateTime at) {
        var p = applied(4, "READY").put("changeType", type).put("changeNo", no);
        p.remove("previousAppliedNo");
        if (type.equals("REPLACE")) p.put("closedReservationNo", no - 1);
        p.putObject("reservation")
                .put("reservationNo", no)
                .put("targetStatus", "ENDED")
                .put("effectiveAt", at.toString())
                .set("flags", flags("ENDED"));
        return p;
    }

    private ObjectNode flags(String status) {
        boolean active = status.equals("ACTIVE");
        boolean managed = !status.equals("ENDED");
        return json.createObjectNode()
                .put("isMapVisible", active || status.equals("PAUSED"))
                .put("isSelectable", active)
                .put("isRentalAllowed", active)
                .put("isPurchaseAllowed", active)
                .put("isPolicySaveAllowed", managed)
                .put("isAssetRegistrationAllowed", managed)
                .put("isAccountManageAllowed", managed);
    }
}
