package com.moduta.integration;

import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.integration.application.ReceiveAssets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.JsonNode;

@IntegrationTest
@SpringBootTest
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
class IntegrationApplicationTest {
    @Autowired
    com.moduta.integration.api.admin.AssetConflictController resolution;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    org.springframework.transaction.support.TransactionTemplate transactions;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.moduta.integration.infra.StationAssetGateway station;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.moduta.integration.infra.BikeAssetGateway bike;

    @Autowired
    com.moduta.integration.application.ApplyAssets applyAssets;

    @Autowired
    com.moduta.integration.application.ResumeAssets resumeAssets;

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder conflicts(
            com.moduta.common.core.user.UserRole role) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/ops/integration/ended/asset-conflicts")
                .with(com.moduta.common.web.testing.TrustedRequests.fromGateway()
                        .tenant(SEOUL)
                        .user(role, "operator"));
    }

    @Test
    @DisplayName("F-ITG-14 운영 종료 지역 ROOT만 미해결 결과 모순 번호를 반복 조회하고 CLOSED 차단과 해결을 구분한다")
    void conflictList() throws Exception {
        var root = com.moduta.common.core.user.UserRole.ROOT;
        var id = prepareBeacon();
        mvc.perform(conflicts(root)).andExpect(status().isConflict());
        permission.apply(state("ENDED", 4, 4));
        mvc.perform(conflicts(root))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        insertConflicts(id);
        jdbc.sql("update exception_case set file_kind='BIKE',line_no=17 where exception_id='a'")
                .update();
        jdbc.sql(
                        "update exception_case set action_status='CLOSED',resolved_at=clock_timestamp(),required_evidence=null where exception_id='c'")
                .update();
        for (var role : List.of(
                com.moduta.common.core.user.UserRole.TENANT_MASTER,
                com.moduta.common.core.user.UserRole.CENTRAL_MASTER,
                com.moduta.common.core.user.UserRole.CITIZEN))
            mvc.perform(conflicts(role)).andExpect(status().isForbidden());
        mvc.perform(conflicts(root).param("tenantId", "002")).andExpect(status().isBadRequest());
        var first = mvc.perform(conflicts(root).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].tenantId").value("001"))
                .andExpect(jsonPath("$.data[0].submissionId").value(id))
                .andExpect(jsonPath("$.data[0].exceptionId").value("a"))
                .andExpect(jsonPath("$.data[0].fileKind").value("BIKE"))
                .andExpect(jsonPath("$.data[0].rowNo").value(17))
                .andExpect(jsonPath("$.data[0].blockedByClosed").value(true))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(first).doesNotContain("secret");
        var next = json.readTree(first).path("page").path("nextCursor").asString();
        mvc.perform(conflicts(root).param("size", "1").param("cursor", next))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].exceptionId").value("b"))
                .andExpect(jsonPath("$.data[0].fileKind").hasJsonPath())
                .andExpect(jsonPath("$.data[0].fileKind").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data[0].rowNo").hasJsonPath())
                .andExpect(jsonPath("$.data[0].rowNo").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(conflicts(root)).andExpect(jsonPath("$.data.length()").value(2));
        jdbc.sql(
                        "update exception_case set action_status='RESOLVED',resolved_at=clock_timestamp(),required_evidence=null where exception_id='a'")
                .update();
        mvc.perform(conflicts(root))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].exceptionId").value("b"));
        assertThat(count("asset_submission where next_attempt_at is not null")).isZero();
    }

    @Autowired
    com.moduta.integration.application.ReadAssetConflicts conflictReader;

    @Test
    @DisplayName("F-ITG-14 ROOT도 배포 지역과 다른 지자체의 결과 모순은 조회할 수 없다")
    void conflictListRegion() {
        assertThatThrownBy(() -> conflictReader.execute("operator", "002", null, 20))
                .isInstanceOf(com.moduta.common.core.error.BusinessException.class);
    }

    private void insertConflicts(String id) {
        jdbc.sql("update asset_submission set status='HELD' where submission_id=?")
                .param(id)
                .update();
        jdbc.sql("""
insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,action_status,required_evidence,is_correction,opened_at,bundle_ref)
select x,'SUBMISSION',?,'F-ITG-14',repeat(x,64),case when x='d' then 'ITG_JOB_CONTENT_CONFLICT' else 'ITG_ASSET_RESULT_CONFLICT' end,'NEEDED','SERVICE_RECORD',false,now(),'secret'
from (values('a'),('b'),('c'),('d')) v(x)
""").param(id).update();
    }

    @Autowired
    com.moduta.common.web.page.CursorCodec cursorCodec;

    @Test
    @DisplayName("F-ITG-14 다음 페이지를 조회해도 첫 페이지 조회 15분 뒤 모든 커서가 만료된다")
    void conflictListExpiry() {
        var id = prepareBeacon();
        permission.apply(state("ENDED", 4, 4));
        insertConflicts(id);
        var clock = com.moduta.common.core.testing.MovableClock.at("2027-01-01T00:00:00");
        com.moduta.common.persistence.DatabaseTime databaseTime = clock::instant;
        var reader =
                new com.moduta.integration.application.ReadAssetConflicts(jdbc, permission, cursorCodec, databaseTime);
        var otherPod =
                new com.moduta.integration.application.ReadAssetConflicts(jdbc, permission, cursorCodec, databaseTime);
        var first = reader.execute("operator", "001", null, 1).page().nextCursor();
        clock.advance(java.time.Duration.ofMillis(200));
        assertThat(otherPod.execute("operator", "001", first, 1).page().nextCursor())
                .isNotNull();
        clock.advance(java.time.Duration.ofMinutes(15).minusMillis(201));
        var second = otherPod.execute("operator", "001", first, 1).page().nextCursor();
        assertThat(reader.execute("operator", "001", second, 1)
                        .data()
                        .getFirst()
                        .exceptionId())
                .isEqualTo("c");
        clock.advance(java.time.Duration.ofMillis(1));
        for (var cursor : List.of(first, second)) {
            assertThatThrownBy(() -> reader.execute("operator", "001", cursor, 1))
                    .hasMessage("목록을 처음부터 다시 조회해 주세요.")
                    .isInstanceOfSatisfying(
                            com.moduta.common.core.error.BusinessException.class,
                            ex -> assertThat(ex.getErrorCode())
                                    .isEqualTo(com.moduta.integration.domain.ProgressError.ITG_INVALID_CURSOR));
        }
        assertThat(reader.execute("operator", "001", null, 1).page().nextCursor())
                .isNotEqualTo(first);
    }

    private String prepareBeacon() {
        return prepareAsset("BEACON");
    }

    private String prepareAsset(String kind) {
        prepare(kind);
        String id = assets.execute(manifest, prefix);
        jdbc.sql("update asset_submission set status='READY' where submission_id=?")
                .param(id)
                .update();
        jdbc.sql(
                        "insert into asset_row(row_id,stage_id,line_no,source_key,validated_data,status) select 'r',stage_id,2,'001-B1','{}','VALID' from asset_stage where submission_id=?")
                .param(id)
                .update();
        return id;
    }

    private void tick(String id) {
        jdbc.sql("update asset_submission set next_attempt_at=null where submission_id=?")
                .param(id)
                .update();
        applyAssets.execute(id);
    }

    private String state(String id) {
        return jdbc.sql("select status from asset_submission where submission_id=?")
                .param(id)
                .query(String.class)
                .single();
    }

    private void replies(java.util.concurrent.atomic.AtomicInteger step) {
        org.mockito.Mockito.when(station.results(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.eq("BEACON"),
                        org.mockito.ArgumentMatchers.isNull()))
                .thenAnswer(call -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive())
                            .isFalse();
                    var root = json.createObjectNode();
                    root.putObject("page").putNull("nextCursor");
                    var data = root.putObject("data")
                            .put("jobId", (String) call.getArgument(0))
                            .put("stage", "BEACON")
                            .put("writesBlocked", false);
                    int n = step.get();
                    if (n == -2) data.put("writesBlocked", true).put("inFlightWrites", 0);
                    if (n == -1) throw new ResourceAccessException("lookup timeout");
                    if (n == 0) data.put("status", "NOT_RECEIVED");
                    else {
                        data.put("status", "COMPLETED")
                                .put("lastResumeSeq", n == 3 ? 1 : 0)
                                .put("completedCount", 1);
                        var row = data.putArray("rows")
                                .addObject()
                                .put("rowNo", 2)
                                .put("sourceKey", n == 4 ? "001-WRONG" : "001-B1")
                                .put("resumeSeq", n == 3 ? 1 : 0);
                        if (n == 2 || n == -2)
                            row.put("status", "FAILED").put("failureReason", "STN_BEACON_UNAVAILABLE");
                        else row.put("status", "SUCCEEDED").put("beaconStatus", "UNINSTALLED");
                    }
                    return root;
                });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    @DisplayName("R-ITG-03 재개 무응답 한도 이후 같은 키·순번·행을 다시 보내고 접수 뒤 중복 전송하지 않는다")
    void replayLostResume(boolean sent) {
        String id = prepareBeacon();
        var step = new java.util.concurrent.atomic.AtomicInteger();
        replies(step);
        when(station.send(anyString(), anyString(), anyString(), any()))
                .thenThrow(new ResourceAccessException("lost"))
                .thenThrow(new ResourceAccessException("lost"))
                .thenAnswer(i -> {
                    var root = json.createObjectNode();
                    root.putObject("data")
                            .put("jobId", (String) i.getArgument(0))
                            .put("stage", "BEACON")
                            .put("resumeSeq", 1)
                            .put("accepted", true);
                    return root;
                });
        assertThatThrownBy(() -> tick(id)).isInstanceOf(ResourceAccessException.class);
        step.set(2);
        tick(id);
        String stage =
                jdbc.sql("select stage_id from asset_stage").query(String.class).single();
        resumeAssets.execute(id, stage, java.util.Set.of("001-B1"), "proof");
        jdbc.sql("update asset_stage set timeout_count=10").update();
        if (!sent) step.set(-1);
        assertThatThrownBy(() -> tick(id)).isInstanceOf(ResourceAccessException.class);
        assertThat(state(id)).isEqualTo("HELD");
        if (!sent) {
            assertThat(count("asset_resume where requested_at is null")).isOne();
            step.set(2);
            jdbc.sql(
                            "insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,file_kind,action_status,required_evidence,is_correction,opened_at) values('other','SUBMISSION',?,'F-ITG-04','other-stage','ITG_JOB_CONTENT_CONFLICT','BIKE','NEEDED','SERVICE_RECORD',false,clock_timestamp())")
                    .param(id)
                    .update();
        }
        due(id);
        assertThat(state(id)).isEqualTo("APPLYING");
        if (!sent) assertThatThrownBy(() -> due(id)).isInstanceOf(ResourceAccessException.class);
        due(id);
        due(id);
        var calls = org.mockito.Mockito.mockingDetails(station).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("send") && "resumptions".equals(i.getArgument(1)))
                .toList();
        assertThat(calls).hasSize(2);
        assertThat(calls.getFirst().getArguments())
                .containsExactly(calls.getLast().getArguments());
        step.set(3);
        due(id);
        assertThat(state(id)).isEqualTo("COMPLETE");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"REJECTED", "ENDED", "DENIED"})
    void noResumeAfterLimit(String condition) {
        String id = prepareBeacon();
        var step = new java.util.concurrent.atomic.AtomicInteger();
        replies(step);
        when(station.send(anyString(), anyString(), anyString(), any()))
                .thenThrow(new ResourceAccessException("lost"))
                .thenThrow(new ResourceAccessException("lost"))
                .thenAnswer(i -> {
                    var root = json.createObjectNode();
                    root.putObject("data")
                            .put("jobId", (String) i.getArgument(0))
                            .put("stage", "BEACON")
                            .put("resumeSeq", 1)
                            .put("accepted", true);
                    return root;
                });
        assertThatThrownBy(() -> tick(id)).isInstanceOf(ResourceAccessException.class);
        step.set(2);
        tick(id);
        String stage =
                jdbc.sql("select stage_id from asset_stage").query(String.class).single();
        resumeAssets.execute(id, stage, java.util.Set.of("001-B1"), "proof");
        jdbc.sql("update asset_stage set timeout_count=10").update();
        assertThatThrownBy(() -> tick(id)).isInstanceOf(ResourceAccessException.class);
        assertThat(state(id)).isEqualTo("HELD");

        if (condition.equals("REJECTED"))
            jdbc.sql("update asset_resume set rejected_at=now()").update();
        if (condition.equals("ENDED")) step.set(-2);
        if (condition.equals("ENDED"))
            jdbc.sql("update tenant_state set status='ENDED'").update();
        if (condition.equals("DENIED")) {
            var denied = json.createObjectNode().set("data", state("REGISTERED", 10, 10));
            when(tenant.status("001")).thenReturn(denied);
        }
        org.mockito.Mockito.clearInvocations(station);
        for (int i = 0; i < 2; i++) {
            if (condition.equals("DENIED")) assertThatThrownBy(() -> due(id)).isInstanceOf(IllegalStateException.class);
            else due(id);
        }
        org.mockito.Mockito.verify(station, org.mockito.Mockito.never())
                .send(anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("F-ITG-04 E3 최초 요청과 열 번의 재시도 후 결과만 대조한다")
    void exhaustedAssets() {
        String id = prepareBeacon();
        when(station.results(anyString(), anyString(), isNull())).thenThrow(new ResourceAccessException("timeout"));
        for (int delay : new int[] {1, 5, 30, 300, 300, 300, 300, 300, 300, 300, 3600}) {
            assertThatThrownBy(() -> tick(id)).isInstanceOf(ResourceAccessException.class);
            assertThat(jdbc.sql(
                                    "select extract(epoch from next_attempt_at-clock_timestamp())::int from asset_submission where submission_id=?")
                            .param(id)
                            .query(Integer.class)
                            .single())
                    .isBetween(delay - 3, delay);
        }
        assertThat(state(id)).isEqualTo("HELD");
        assertThat(count("alert_request where kind='EXHAUSTED'")).isOne();
        org.mockito.Mockito.reset(station);
        replies(new java.util.concurrent.atomic.AtomicInteger());
        due(id);
        org.mockito.Mockito.verify(station, org.mockito.Mockito.never())
                .send(anyString(), anyString(), anyString(), any());
        assertThat(state(id)).isEqualTo("APPLYING");
        String job = jdbc.sql("select job_id from asset_submission")
                .query(String.class)
                .single();
        when(station.send(anyString(), anyString(), anyString(), any())).thenAnswer(i -> {
            var ack = json.createObjectNode();
            ack.putObject("data")
                    .put("jobId", job)
                    .put("stage", "BEACON")
                    .put("batchNo", 1)
                    .put("accepted", true);
            return ack;
        });
        applyAssets.execute(id);
        applyAssets.execute(id);
        org.mockito.Mockito.verify(station)
                .send(
                        org.mockito.ArgumentMatchers.eq(job),
                        org.mockito.ArgumentMatchers.eq("batches"),
                        org.mockito.ArgumentMatchers.eq(job + ":BEACON:batch:1"),
                        any());
        assertThat(count("asset_stage where timeout_count=0")).isOne();
        assertThat(count("alert_request where kind='EXHAUSTED'")).isOne();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"ENDED", "blocked", "missing", "other", "accepted"})
    @DisplayName("F-ITG-15 종료·차단·불명확·다른 보류·기존 접수와 모순이면 자동 재개하지 않는다")
    void keepHeld(String reason) {
        String id = prepareBeacon();
        jdbc.sql("update asset_submission set status='HELD',job_id='job'").update();
        if (!reason.equals("other"))
            jdbc.sql("update asset_stage set timeout_count=11").update();
        if (reason.equals("ENDED"))
            jdbc.sql("update tenant_state set status='ENDED'").update();
        if (reason.equals("accepted"))
            jdbc.sql(
                            "insert into asset_batch(batch_id,stage_id,batch_no,row_count,payload_hash,sent_at,accepted_at) select 'old',stage_id,1,1,repeat('a',64),now(),now() from asset_stage")
                    .update();
        var page = json.createObjectNode();
        var data = page.putObject("data")
                .put("jobId", "job")
                .put("stage", "BEACON")
                .put("status", "NOT_RECEIVED");
        if (!reason.equals("missing")) data.put("writesBlocked", reason.equals("blocked"));
        when(station.results(anyString(), anyString(), isNull())).thenReturn(page);
        due(id);
        assertThat(state(id)).isEqualTo("HELD");
        org.mockito.Mockito.verify(station, org.mockito.Mockito.never())
                .send(anyString(), anyString(), anyString(), any());
    }

    private void due(String id) {
        jdbc.sql("update asset_submission set next_attempt_at=now()-interval '1 second' where submission_id=?")
                .param(id)
                .update();
        applyAssets.execute(id);
    }

    @Test
    @DisplayName("F-ITG-04 E6 정체 경보는 한 번 발행하고 조회를 유지한다")
    void stalledAssets() {
        String id = prepareBeacon();
        when(station.results(anyString(), anyString(), isNull())).thenAnswer(i -> {
            var root = json.createObjectNode();
            root.putObject("data")
                    .put("jobId", (String) i.getArgument(0))
                    .put("stage", "BEACON")
                    .put("status", "PROCESSING")
                    .put("completedCount", 0)
                    .put("lastResumeSeq", 0);
            return root;
        });
        tick(id);
        assertThat(count("alert_request")).isZero();
        jdbc.sql("update asset_stage set progress_at=now()-interval '61 minutes'")
                .update();
        tick(id);
        tick(id);
        assertThat(count("alert_request where kind='STALLED' and error_class='ITG_ASSET_STALLED'"))
                .isOne();
        assertThat(state(id)).isEqualTo("APPLYING");
    }

    @Test
    @DisplayName("F-ITG-04 E5 내용 충돌이면 같은 작업 전송을 중단한다")
    void conflictAssets() {
        String id = prepareBeacon();
        replies(new java.util.concurrent.atomic.AtomicInteger());
        when(station.send(anyString(), anyString(), anyString(), any()))
                .thenThrow(RemoteCallException.error("station", 409, "STN_IMPORT_CONFLICT"));
        assertThatThrownBy(() -> tick(id)).isInstanceOf(RemoteCallException.class);
        tick(id);
        assertThat(state(id)).isEqualTo("HELD");
        assertThat(count("exception_case where error_class='ITG_JOB_CONTENT_CONFLICT'"))
                .isOne();
        org.mockito.Mockito.verify(station).send(anyString(), anyString(), anyString(), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"STN_RESUME_UNAVAILABLE", "STN_REGISTRATION_BLOCKED"})
    @DisplayName("F-ITG-04 재개 409는 거절 순번을 저장하고 원본을 다시 대조한다")
    void rejectedResume(String error) {
        String id = prepareBeacon();
        var step = new java.util.concurrent.atomic.AtomicInteger();
        replies(step);
        when(station.send(anyString(), anyString(), anyString(), any()))
                .thenThrow(new ResourceAccessException("lost"))
                .thenThrow(RemoteCallException.error("station", 409, error));
        assertThatThrownBy(() -> tick(id)).isInstanceOf(ResourceAccessException.class);
        step.set(2);
        tick(id);
        String stage =
                jdbc.sql("select stage_id from asset_stage").query(String.class).single();
        resumeAssets.execute(id, stage, java.util.Set.of("001-B1"), "proof");
        assertThatThrownBy(() -> tick(id)).isInstanceOf(RemoteCallException.class);
        if (error.equals("STN_REGISTRATION_BLOCKED"))
            assertThat(count("exception_case where error_class='ITG_ASSET_PAUSED'"))
                    .isOne();
        assertThat(count("asset_resume where rejected_at is not null and accepted_at is null"))
                .isOne();
        step.set(1);
        due(id);
        assertThat(state(id)).isEqualTo("COMPLETE");
        assertThat(count("asset_row where status='SUCCESS' and result_seq=0")).isOne();
    }

    @Test
    @DisplayName("F-ITG-04 E5 보관한 묶음의 내용 확인값이 다르면 전송하지 않는다")
    void localContentConflict() {
        String id = prepareBeacon();
        replies(new java.util.concurrent.atomic.AtomicInteger());
        jdbc.sql(
                        "insert into asset_batch(batch_id,stage_id,batch_no,row_count,payload_hash,sent_at) select 'old',stage_id,1,1,repeat('a',64),now() from asset_stage where submission_id=?")
                .param(id)
                .update();
        tick(id);
        assertThat(state(id)).isEqualTo("HELD");
        assertThat(count("asset_batch where batch_id='old' and payload_hash=repeat('a',64)"))
                .isOne();
        org.mockito.Mockito.verify(station, org.mockito.Mockito.never())
                .send(anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("F-ITG-04 운영 종료로 등록이 차단된 행은 정체와 구분한다")
    void blockedReason() {
        String id = prepareBeacon();
        replies(new java.util.concurrent.atomic.AtomicInteger());
        when(station.send(anyString(), anyString(), anyString(), any())).thenThrow(new ResourceAccessException("lost"));
        assertThatThrownBy(() -> tick(id)).isInstanceOf(ResourceAccessException.class);
        org.mockito.Mockito.reset(station);
        when(station.results(anyString(), anyString(), isNull())).thenAnswer(i -> {
            var root = json.createObjectNode();
            root.putObject("page").putNull("nextCursor");
            root.putObject("data")
                    .put("jobId", (String) i.getArgument(0))
                    .put("stage", "BEACON")
                    .put("status", "BLOCKED")
                    .put("completedCount", 1)
                    .put("lastResumeSeq", 0)
                    .put("writesBlocked", true)
                    .put("inFlightWrites", 0)
                    .putArray("rows")
                    .addObject()
                    .put("rowNo", 2)
                    .put("sourceKey", "001-B1")
                    .put("resumeSeq", 0)
                    .put("status", "NOT_REGISTERED")
                    .put("notRegistered", true)
                    .put("failureReason", "STN_WRITE_BLOCKED");
            return root;
        });
        tick(id);
        assertThat(count("exception_case where error_class='ITG_ASSET_PAUSED'")).isOne();
    }

    @Test
    @DisplayName("응답 유실 후 결과가 일치할 때만 완료하고 재전송하지 않는다")
    void lostAck() {
        String id = prepareBeacon();
        var step = new java.util.concurrent.atomic.AtomicInteger();
        replies(step);
        org.mockito.Mockito.when(station.send(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any()))
                .thenThrow(new IllegalStateException("응답 유실"));
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        step.set(4);
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        assertThat(state(id)).isEqualTo("APPLYING");
        step.set(1);
        tick(id);
        assertThat(state(id)).isEqualTo("COMPLETE");
        org.mockito.Mockito.verify(station)
                .send(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.eq("batches"),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verifyNoInteractions(bike);
    }

    @Test
    @DisplayName("F-ITG-14 유실된 재개는 종료 뒤 전송하지 않고 명시적 미등록 근거가 있을 때만 확정한다")
    void endedResume() {
        String id = prepareBeacon();
        var step = new java.util.concurrent.atomic.AtomicInteger();
        replies(step);
        org.mockito.Mockito.when(station.send(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any()))
                .thenThrow(new IllegalStateException("lost"));
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        step.set(2);
        tick(id);
        String stage =
                jdbc.sql("select stage_id from asset_stage").query(String.class).single();
        resumeAssets.execute(id, stage, java.util.Set.of("001-B1"), "proof");
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        jdbc.sql("update tenant_state set status='ENDED'").update();
        String job = jdbc.sql("select job_id from asset_submission")
                .query(String.class)
                .single();
        var page = json.createObjectNode();
        page.putObject("page").putNull("nextCursor");
        var data = page.putObject("data")
                .put("jobId", job)
                .put("stage", "BEACON")
                .put("status", "COMPLETED")
                .put("writesBlocked", true)
                .put("inFlightWrites", 0)
                .put("lastResumeSeq", 0)
                .put("completedCount", 1);
        var row = data.putArray("rows")
                .addObject()
                .put("rowNo", 2)
                .put("sourceKey", "001-B1")
                .put("resumeSeq", 0)
                .put("status", "FAILED")
                .put("notRegistered", false);
        org.mockito.Mockito.reset(station);
        org.mockito.Mockito.when(station.results(job, "BEACON", null)).thenReturn(page);
        tick(id);
        assertThat(
                        count(
                                "asset_submission where next_attempt_at between now()+interval '59 minutes' and now()+interval '61 minutes'"))
                .isOne();
        assertThat(count("asset_resume_row where confirmed_at is null")).isOne();
        row.put("notRegistered", true);
        data.putNull("inFlightWrites");
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        data.put("inFlightWrites", 0);
        tick(id);
        tick(id);
        assertThat(count("asset_resume_row where confirmed_at is not null and result_code='NOT_REGISTERED'"))
                .isOne();
        assertThat(count("asset_row where status='NOT_REGISTERED' and result_seq=1 and final_proof is not null"))
                .isOne();
        assertThat(count("asset_stage where status='FINISHED' and confirmed_rows=1"))
                .isOne();
        assertThat(state(id)).isEqualTo("HELD");
        org.mockito.Mockito.verify(station, org.mockito.Mockito.never())
                .send(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("등록 실패는 정정 근거와 같은 키로만 재개하고 예외를 닫는다")
    void resumeFailed() {
        String id = prepareBeacon();
        var step = new java.util.concurrent.atomic.AtomicInteger();
        replies(step);
        org.mockito.Mockito.when(station.send(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive())
                            .isFalse();
                    var root = json.createObjectNode();
                    root.putObject("data")
                            .put("jobId", (String) call.getArgument(0))
                            .put("stage", "BEACON")
                            .put("accepted", true)
                            .put("batchNo", 1)
                            .put("resumeSeq", 1);
                    return root;
                });
        tick(id);
        step.set(2);
        tick(id);
        assertThat(state(id)).isEqualTo("HELD");
        String stage =
                jdbc.sql("select stage_id from asset_stage").query(String.class).single();
        jdbc.sql(
                        "update tenant_state set decision_flags=jsonb_set(decision_flags,'{isAssetRegistrationAllowed}','false')")
                .update();
        assertThatThrownBy(() -> resumeAssets.execute(id, stage, java.util.Set.of("001-B1"), "proof"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(state(id)).isEqualTo("HELD");
        jdbc.sql(
                        "update tenant_state set decision_flags=jsonb_set(decision_flags,'{isAssetRegistrationAllowed}','true')")
                .update();
        assertThatThrownBy(() -> resumeAssets.execute(id, stage, java.util.Set.of("001-X"), "proof"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(resumeAssets.execute(id, stage, java.util.Set.of("001-B1"), "proof"))
                .isOne();
        tick(id);
        step.set(3);
        tick(id);
        assertThat(state(id)).isEqualTo("COMPLETE");
        assertThat(jdbc.sql("select action_status from exception_case where target_ref='r'")
                        .query(String.class)
                        .single())
                .isEqualTo("RESOLVED");
    }

    @Test
    @DisplayName("F-ITG-04 재개 시 등록 성공 및 영구 차단 제외와 같은 대여소 행 집합 보존")
    void resumeSelection() {
        String id = prepareBeacon();
        var step = new java.util.concurrent.atomic.AtomicInteger();
        replies(step);
        org.mockito.Mockito.when(station.send(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive())
                            .isFalse();
                    var root = json.createObjectNode();
                    root.putObject("data")
                            .put("jobId", (String) call.getArgument(0))
                            .put("stage", "BEACON")
                            .put("accepted", true)
                            .put("batchNo", 1)
                            .put("resumeSeq", 1);
                    return root;
                });
        tick(id);
        step.set(2);
        tick(id);
        String stage =
                jdbc.sql("select stage_id from asset_stage").query(String.class).single();
        jdbc.sql("""
insert into asset_row(row_id,stage_id,line_no,source_key,validated_data,status,batch_id,result_seq,checked_at,assigned_id,reason_code)
select 's',stage_id,3,'done','{}'::jsonb,'SUCCESS',batch_id,0,now(),'done',null from asset_row where row_id='r'
union all select 'x',stage_id,4,'revoked','{}'::jsonb,'FAILED',batch_id,0,now(),null,'BIK_ROW_KEY_REVOKED' from asset_row where row_id='r'
""").update();
        for (String key : java.util.List.of("done", "revoked"))
            assertThatThrownBy(() -> resumeAssets.execute(id, stage, java.util.Set.of(key), "proof"))
                    .isInstanceOf(IllegalArgumentException.class);
        jdbc.sql(
                        "update asset_row set validated_data=jsonb_build_object('stationId','one'),reason_code='BIK_ROW_KEY_CONFLICT' where status='FAILED'")
                .update();
        assertThatThrownBy(() -> resumeAssets.execute(id, stage, java.util.Set.of("001-B1"), "proof"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(resumeAssets.execute(id, stage, java.util.Set.of("001-B1", "revoked"), "proof"))
                .isOne();
    }

    @Test
    @DisplayName("대여소 결과 확정 후에만 자전거를 전송하고 두 발급 번호를 연결한다")
    void stationsBeforeBikes() {
        completeDataset();
    }

    private void completeDataset() {
        prepare();
        jdbc.sql(
                        "insert into source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,mapping_version,location_ref,valid_from,is_number_reused) values('S','SEOUL','SYS','DATASET','V1','V1','001/assets/dataset/SEOUL',now()-interval '1 day',false)")
                .update();
        var request = new ReceiveAssets.Manifest(
                "001",
                "S",
                "SEOUL",
                "SYS",
                "V1",
                "V1",
                "DATASET",
                "V1",
                "DATA",
                java.time.OffsetDateTime.parse("2099-01-01T00:00:00Z"),
                List.of(
                        new ReceiveAssets.FileEntry("STATION", "station.csv", 12, 1, "a".repeat(64)),
                        new ReceiveAssets.FileEntry("BIKE", "bike.csv", 12, 1, "b".repeat(64))));
        String id = assets.execute(request, "001/assets/dataset/SEOUL");
        jdbc.sql("update asset_submission set status='READY' where submission_id=?")
                .param(id)
                .update();
        jdbc.sql("""
 insert into asset_row(row_id,stage_id,line_no,source_key,validated_data,status)
 select kind,stage_id,2,kind,case when kind='STATION' then '{"latitude":"37","longitude":"127","rackCount":"2","stationName":"00102. 서울역","sourceStationId":"STATION","address":"서울","districtCode":"11110","adminDongCode":"1111051500"}'::jsonb
 else '{"bikeType":"일반형","devicePublicKey":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAE="}'::jsonb end,'VALID' from asset_stage where submission_id=?
 """).param(id).update();
        datasetReplies("");
        tick(id);
        tick(id);
        org.mockito.Mockito.verifyNoInteractions(bike);
        tick(id);
        tick(id);
        assertThat(state(id)).isEqualTo("COMPLETE");
        var snapshot = new com.moduta.integration.application.StationNumbers(jdbc, permission).execute();
        assertThat(snapshot.stations()).hasSize(1);
        assertThat(snapshot.stations().getFirst().stationNo()).isEqualTo("102");
        assertThat(jdbc.sql("select count(*) from asset_identity")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        checkRevisions();
    }

    @Test
    @DisplayName("같은 지역 Prediction만 공개 번호의 빈 스냅샷을 받을 수 있다")
    void stationNumbersScope() throws Exception {
        String path = "/internal/integration/station-numbers";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                        .with(fromService(ServiceModule.PREDICTION, SEOUL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stations").isEmpty());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                        .with(fromService(ServiceModule.BIKE, SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ITG_CALLER_DENIED"));
    }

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

    @Autowired
    org.springframework.test.web.servlet.MockMvc mvc;

    @org.junit.jupiter.api.io.TempDir
    static java.nio.file.Path noticeRoot;

    @org.springframework.test.context.DynamicPropertySource
    static void noticeProperties(org.springframework.test.context.DynamicPropertyRegistry r) {
        r.add("moduta.assets.notice-root", () -> noticeRoot.toString());
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(String body) {
        return post("/internal/integration/asset-submissions")
                .contentType("application/json")
                .content(body);
    }

    private org.springframework.test.web.servlet.ResultActions send(String body) throws Exception {
        return mvc.perform(request(body).with(fromService(ServiceModule.INTEGRATION, SEOUL)));
    }

    private String notice() throws Exception {
        prepare();
        String key = prefix + "/V1/B1/manifest.json";
        var path = noticeRoot.resolve(key);
        java.nio.file.Files.createDirectories(path.getParent());
        byte[] csv = new byte[12];
        java.nio.file.Files.write(path.resolveSibling("a.csv"), csv);
        byte[] data = json.writeValueAsString(manifest)
                .replace("a".repeat(64), ReceiveAssets.digest(csv))
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.nio.file.Files.write(path, data);
        return json.writeValueAsString(new com.moduta.integration.application.AssetNotice.Notice(
                "001", "SEOUL", "BEACON", "B1", "V1", key, ReceiveAssets.digest(data), manifest.expiresAt()));
    }

    @Test
    @DisplayName("API-ITG-12 응답 유실 후 원본과 Tenant 없이 같은 제출 번호 복구, 판 충돌 차단")
    void noticeReplay() throws Exception {
        String body = notice();
        var first = send(body)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        java.nio.file.Files.delete(noticeRoot.resolve(prefix + "/V1/B1/manifest.json"));
        org.mockito.Mockito.reset(tenant);
        var second =
                send(body).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(second).at("/data/submissionId").asString())
                .isEqualTo(jdbc.sql("select submission_id from asset_submission")
                        .query(String.class)
                        .single())
                .isEqualTo(json.readTree(first).at("/data/submissionId").asString());
        send(body.replace("2099", "2098")).andExpect(status().isConflict());
        org.mockito.Mockito.verifyNoInteractions(tenant);
        assertThat(count("asset_stage")).isOne();
    }

    @Test
    @DisplayName("API-ITG-12 호출자·관할·경로·파일 검증")
    void noticeDenied() throws Exception {
        String body = notice();
        mvc.perform(request(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ITG_UNAUTHENTICATED_SERVICE"));
        mvc.perform(request(body).with(fromService(ServiceModule.BIKE, SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ITG_CALLER_DENIED"));
        send(body.replace("001", "002"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ITG_CALLER_DENIED"));
        send(body.replace("/assets/", "/../")).andExpect(status().isBadRequest());
        java.nio.file.Files.writeString(noticeRoot.resolve(prefix + "/V1/B1/a.csv"), "bad");
        send(body).andExpect(status().isBadRequest());
        assertThat(count("asset_submission")).isZero();
    }

    @Test
    @DisplayName("API-ITG-12 상태 조회 실패 후 게시자가 같은 목록을 재통지")
    void noticeRecovery() throws Exception {
        String body = notice();
        org.mockito.Mockito.when(tenant.status("001"))
                .thenThrow(com.moduta.common.core.error.RemoteCallException.noResponse(
                        "tenant", new java.io.IOException()))
                .thenReturn(json.readTree(source));
        send(body)
                .andExpect(status().isServiceUnavailable())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code")
                        .value("ITG_STATE_UNAVAILABLE"));
        assertThat(count("asset_submission")).isZero();
        assertThat(count("exception_case")).isOne();
        send(body).andExpect(status().isCreated());
        assertThat(count("asset_submission")).isOne();
    }

    @Test
    @DisplayName("API-ITG-12 거절 이후 파일 목록이 같아도 원문이 바뀌면 거절 기록을 유지하고 최초 통지만 접수")
    void rejectedNoticeConflict() throws Exception {
        String body = notice();
        var path = noticeRoot.resolve(prefix + "/V1/B1/manifest.json");
        byte[] original = java.nio.file.Files.readAllBytes(path);
        byte[] changed = java.util.Arrays.copyOf(original, original.length + 1);
        changed[original.length] = 32;
        String altered = body.replace(ReceiveAssets.digest(original), ReceiveAssets.digest(changed));
        org.mockito.Mockito.when(tenant.status("001"))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"))
                .thenReturn(json.readTree(source));
        send(body).andExpect(status().isServiceUnavailable());
        var fingerprint = jdbc.sql("select input_hash from exception_case where resolved_at is null")
                .query(String.class)
                .single();
        java.nio.file.Files.write(path, changed);
        send(altered).andExpect(status().isConflict());
        org.mockito.Mockito.verify(tenant, org.mockito.Mockito.times(1)).status("001");
        assertThat(count("asset_submission")).isZero();
        assertThat(jdbc.sql("select input_hash from exception_case where resolved_at is null")
                        .query(String.class)
                        .single())
                .isEqualTo(fingerprint);
        java.nio.file.Files.write(path, original);
        send(body).andExpect(status().isCreated());
        assertThat(jdbc.sql("select notice_hash from asset_submission")
                        .query(String.class)
                        .single())
                .isEqualTo(fingerprint);
        send(body).andExpect(status().isOk());
    }

    @Test
    @DisplayName("API-ITG-12 거절 뒤 만료 시각만 바뀌면 저장소 접근 전에 충돌을 반환한다")
    void reviewExpiryConflict() throws Exception {
        String body = notice();
        org.mockito.Mockito.when(tenant.status("001"))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"))
                .thenReturn(json.readTree(source));
        send(body).andExpect(status().isServiceUnavailable());
        String changed = body.replace("2099", "2098");
        var file = noticeRoot.resolve(prefix + "/V1/B1/manifest.json");
        var bytes = java.nio.file.Files.readAllBytes(file);
        send(changed)
                .andExpect(status().isConflict())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code")
                        .value("ITG_NOTICE_CONFLICT"));
        java.nio.file.Files.delete(file);
        send(changed).andExpect(status().isConflict());
        assertThat(count("exception_case where resolved_at is null")).isOne();
        assertThat(count("asset_submission")).isZero();
        org.mockito.Mockito.verify(tenant, org.mockito.Mockito.times(1)).status("001");
        java.nio.file.Files.write(file, bytes);
        send(body).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("F-ITG-01 명시적 거절은 정기 점검 없이 수신기 재시작 후 동일 목록으로 접수한다")
    void reviewDeniedRecovery() throws Exception {
        notice();
        var denied = json.createObjectNode().set("data", state("REGISTERED", 1, 1));
        var ready = json.createObjectNode().set("data", state("READY", 2, 2));
        org.mockito.Mockito.when(tenant.status("001")).thenReturn(denied).thenReturn(ready);
        new com.moduta.integration.infra.LocalAssetInbox(noticeRoot.toString(), assets, permission, json).poll();
        assertThat(
                        count(
                                "exception_case where error_class='ITG_INTAKE_DENIED' and notice_reason='DENIED' and resolved_at is null"))
                .isOne();
        assertThat(count("asset_submission")).isZero();
        refusals.recheck();
        org.mockito.Mockito.verify(tenant, org.mockito.Mockito.times(1)).status("001");
        var restarted =
                new com.moduta.integration.infra.LocalAssetInbox(noticeRoot.toString(), assets, permission, json);
        restarted.poll();
        restarted.poll();
        assertThat(count("asset_submission")).isOne();
        assertThat(count("asset_stage")).isOne();
        assertThat(count("exception_case where resolved_at is null")).isZero();
        org.mockito.Mockito.verify(tenant, org.mockito.Mockito.times(2)).status("001");
    }

    @Test
    @DisplayName("API-ITG-12 등록 불가와 상태 확인 실패, 저장소 장애를 구분한다")
    void blockedOrUnavailable() throws Exception {
        String body = notice();
        var registered = json.createObjectNode().set("data", state("REGISTERED", 1, 1));
        var ended = json.createObjectNode().set("data", state("ENDED", 2, 2));
        org.mockito.Mockito.when(tenant.status("001"))
                .thenReturn(registered)
                .thenReturn(ended)
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"));
        for (int i = 0; i < 2; i++)
            send(body)
                    .andExpect(status().isConflict())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code")
                            .value("ITG_STATE_BLOCKED"));
        send(body)
                .andExpect(status().isServiceUnavailable())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code")
                        .value("ITG_STATE_UNAVAILABLE"));
        java.nio.file.Files.delete(noticeRoot.resolve(prefix + "/V1/B1/manifest.json"));
        send(body)
                .andExpect(status().isServiceUnavailable())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code")
                        .value("ITG_UNAVAILABLE"));
        assertThat(count("asset_submission")).isZero();
    }

    @Test
    @DisplayName("F-ITG-01 정정본의 상태 확인 실패는 자료 정정 요청이 아니다")
    void correctionPermissionFailure() {
        prepare();
        var node = (tools.jackson.databind.node.ObjectNode) json.readTree(json.writeValueAsBytes(manifest));
        node.put("previousId", "old").put("correctionRef", "proof");
        var correction = json.treeToValue(node, ReceiveAssets.Manifest.class);
        org.mockito.Mockito.when(tenant.status("001"))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"));
        assertThatThrownBy(() -> assets.execute(correction, prefix))
                .isInstanceOf(org.springframework.web.client.ResourceAccessException.class);
        assertThat(
                        count(
                                "exception_case where error_class='ITG_INTAKE_DENIED' and notice_reason='UNAVAILABLE' and not is_correction"))
                .isOne();
    }

    private com.moduta.common.event.EventEnvelope noticeEvent(String type, String status, int applied, int change) {
        var payload = (tools.jackson.databind.node.ObjectNode) state(status, applied, change);
        payload.put("changeNo", change).put("changeType", type);
        payload.remove("latestChangeNo");
        return new com.moduta.common.event.EventEnvelope(
                java.util.UUID.randomUUID(),
                "EV-TNT-02",
                1,
                java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC),
                "001",
                payload);
    }

    @Test
    @DisplayName("F-ITG-05 준비 확정이 활성 뒤 도착해도 적용별 예약을 보존하고 사본은 되돌리지 않는다")
    void lateReadyEvent() {
        var active = json.createObjectNode().set("data", state("ACTIVE", 4, 4));
        org.mockito.Mockito.when(tenant.status("001")).thenReturn(active);
        listener.handle(noticeEvent("SCHEDULE", "READY", 2, 3));
        assertThat(count("tenant_followup where applied_no=2")).isZero();
        var ready = noticeEvent("APPLY", "READY", 2, 2);
        listener.handle(ready);
        listener.handle(ready);
        listener.handle(noticeEvent("APPLY", "READY", 2, 2));
        assertThat(count("tenant_followup where applied_no=2")).isEqualTo(3);
        assertThat(count("tenant_followup where applied_no=4")).isEqualTo(3);
        assertThat(count("tenant_state where applied_no=4 and status='ACTIVE'")).isOne();
    }

    @Test
    @DisplayName("F-ITG-05 구버전이 이미 저장한 종료 사본의 빠진 예약만 복구한다")
    void repairEnded() {
        var ended = state("ENDED", 5, 5);
        permission.apply(ended);
        jdbc.sql("delete from tenant_followup where task<>'STOP_REGISTRATION'").update();
        jdbc.sql("update tenant_followup set completed_at=now()").update();
        org.mockito.Mockito.when(tenant.status("001"))
                .thenReturn(json.createObjectNode().set("data", ended));
        permission.refresh();
        permission.refresh();
        assertThat(count("tenant_followup where applied_no=5")).isEqualTo(3);
        assertThat(count("tenant_followup where completed_at is not null")).isOne();
    }

    private void prepare() {
        prepare("BEACON");
    }

    private void prepare(String kind) {
        prefix = "001/assets/" + kind.toLowerCase(java.util.Locale.ROOT) + "/SEOUL";
        jdbc.sql("""
 insert into source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,mapping_version,location_ref,valid_from,is_number_reused)
 values('CFG','SEOUL','SYS',?,'V1','V1',?,now()-interval '1 day',false)
 """).params(kind, prefix).update();
        source = """
 {"data":{"tenantId":"001","operationStatus":"PAUSED","appliedNo":3,"latestChangeNo":3,"appliedAt":"2026-12-28T00:00:00Z","checkedAt":"2026-12-28T00:01:00Z","flags":{"isAssetRegistrationAllowed":true}}}
 """;
        org.mockito.Mockito.when(tenant.status("001")).thenReturn(json.readTree(source));
        var file = new com.moduta.integration.application.ReceiveAssets.FileEntry(kind, "a.csv", 12, 1, "a".repeat(64));
        manifest = new com.moduta.integration.application.ReceiveAssets.Manifest(
                "001",
                "CFG",
                "SEOUL",
                "SYS",
                "V1",
                "V1",
                kind,
                "V1",
                "B1",
                java.time.OffsetDateTime.parse("2099-01-01T00:00:00Z"),
                List.of(file));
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

    @Autowired
    com.moduta.integration.application.AssetRefusals refusals;

    private int count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Integer.class).single();
    }

    private tools.jackson.databind.JsonNode state(String status, int applied, int change) {
        var data = json.createObjectNode()
                .put("tenantId", "001")
                .put("operationStatus", status)
                .put("appliedNo", applied)
                .put("latestChangeNo", change)
                .put("appliedAt", "2026-12-28T00:00:00Z")
                .put("checkedAt", "2026-12-28T00:01:00Z");
        data.putObject("flags")
                .put(
                        "isAssetRegistrationAllowed",
                        !List.of("REGISTERED", "ENDED").contains(status));
        return data;
    }

    @Test
    @DisplayName("F-ITG-05 예정 등록·교체·취소는 실행하지 않고 실제 준비·활성·중지·종료만 예약")
    void transitions() {
        permission.apply(state("REGISTERED", 1, 1));
        assertThat(count("tenant_followup")).isZero();
        permission.apply(state("READY", 2, 2));
        for (int n : List.of(3, 4)) {
            var data = json.createObjectNode().setAll((tools.jackson.databind.node.ObjectNode) state("READY", 2, n));
            data.putObject("reservation")
                    .put("reservationNo", n)
                    .put("targetStatus", "ENDED")
                    .put("effectiveAt", "2026-12-29T00:00:00Z")
                    .putObject("flags");
            permission.apply(data);
        }
        permission.apply(state("READY", 2, 5));
        assertThat(count("tenant_followup")).isEqualTo(3);
        permission.apply(state("ACTIVE", 6, 6));
        permission.apply(state("PAUSED", 7, 7));
        permission.apply(state("ACTIVE", 8, 8));
        permission.apply(state("ENDED", 9, 9));
        permission.apply(state("ENDED", 9, 9));
        assertThat(count("tenant_followup")).isEqualTo(14);
        assertThat(jdbc.sql("select task from tenant_followup where applied_no=7")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("PAUSE_POLICY", "PAUSE_MEMBERS");
    }

    @Autowired
    org.flywaydb.core.Flyway flyway;

    @Test
    @DisplayName("F-ITG-05 두 번째 예약 실패 시 적용 번호와 첫 예약도 롤백")
    void rollbackWork() {
        permission.apply(state("REGISTERED", 1, 1));
        var owner = JdbcClient.create(flyway.getConfiguration().getDataSource());
        owner.sql(
                        "alter table r001_integration.tenant_followup add constraint test_failure check(task <> 'PREPARE_POLICY')")
                .update();
        try {
            assertThatThrownBy(() -> permission.apply(state("READY", 2, 2)))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(jdbc.sql("select applied_no from tenant_state")
                            .query(Long.class)
                            .single())
                    .isEqualTo(1);
            assertThat(count("tenant_followup")).isZero();
        } finally {
            owner.sql("alter table r001_integration.tenant_followup drop constraint test_failure")
                    .update();
        }
        permission.apply(state("READY", 2, 2));
        assertThat(count("tenant_followup")).isEqualTo(3);
    }

    @Test
    @DisplayName("F-ITG-05 동일 적용 확정 동시 대조 시 작업별 한 번만 예약")
    void concurrentWork() throws Exception {
        var data = state("ACTIVE", 4, 4);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            var calls = java.util.stream.IntStream.range(0, 4)
                    .mapToObj(i -> pool.submit(() -> permission.apply(data)))
                    .toList();
            for (var call : calls) assertThat(call.get()).isEqualTo(4);
        }
        assertThat(count("tenant_followup")).isEqualTo(3);
    }

    @Test
    @DisplayName("F-ITG-01 E1 재기동 뒤 상태만 재확인하고 동일 목록 재통지 시에만 접수")
    void restartCheck() {
        prepare();
        org.mockito.Mockito.when(tenant.status("001"))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"))
                .thenReturn(json.readTree(source));
        assertThatThrownBy(() -> assets.execute(manifest, prefix))
                .isInstanceOf(org.springframework.web.client.ResourceAccessException.class);
        assertThat(assets.waiting(manifest)).isTrue();
        var restarted = new com.moduta.integration.infra.TenantStatusSchedule(permission, followups, refusals);
        restarted.checkRejectedAssets();
        restarted.checkRejectedAssets();
        org.mockito.Mockito.verify(tenant, org.mockito.Mockito.times(2)).status("001");
        assertThat(assets.waiting(manifest)).isFalse();
        assertThat(count("asset_submission")).isZero();
        var id = assets.execute(manifest, prefix);
        assertThat(count("exception_case where resolved_at is null")).isZero();
        assertThat(assets.execute(manifest, prefix)).isEqualTo(id);
    }

    @Test
    @DisplayName("F-ITG-01 E1 정상적인 접수 불가와 타 지역 거절은 재점검 대상에서 제외")
    void noPolling() {
        prepare();
        org.mockito.Mockito.when(tenant.status("001"))
                .thenReturn(
                        json.createObjectNode().set("data", state("REGISTERED", 1, 1)),
                        json.readTree(source.replace("001", "002")));
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> assets.execute(manifest, prefix)).isInstanceOf(IllegalStateException.class);
            refusals.recheck();
        }
        org.mockito.Mockito.verify(tenant, org.mockito.Mockito.times(2)).status("001");
        assertThat(count("asset_submission")).isZero();
    }

    @Test
    @DisplayName("F-ITG-01 E1 판정 누락과 모순을 다시 확인하고 거절 중 같은 판 내용 변경 차단")
    void flags() {
        prepare();
        org.mockito.Mockito.when(tenant.status("001"))
                .thenReturn(
                        json.readTree(source.replace("isAssetRegistrationAllowed", "missing")),
                        json.readTree(source.replace("true", "false")),
                        json.readTree(source));
        assertThatThrownBy(() -> assets.execute(manifest, prefix)).isInstanceOf(IllegalStateException.class);
        refusals.recheck();
        assertThat(assets.waiting(manifest)).isTrue();
        refusals.recheck();
        var changed = json.readValue(
                json.writeValueAsString(manifest).replace("a".repeat(64), "b".repeat(64)),
                com.moduta.integration.application.ReceiveAssets.Manifest.class);
        assertThatThrownBy(() -> assets.execute(changed, prefix)).hasMessage("동일 판 내용 충돌");
        assertThat(count("exception_case where resolved_at is null")).isOne();
        assertThat(count("asset_submission")).isZero();
    }

    private void datasetReplies(String keyPrefix) {
        var sent = new java.util.HashSet<String>();
        org.mockito.stubbing.Answer<JsonNode> read = call -> {
            String stage = call.getArgument(1);
            var root = json.createObjectNode();
            root.putObject("page").putNull("nextCursor");
            var data = root.putObject("data")
                    .put("jobId", (String) call.getArgument(0))
                    .put("stage", stage)
                    .put("writesBlocked", false);
            if (!sent.contains(stage)) data.put("status", "NOT_RECEIVED");
            else
                data.put("status", "COMPLETED")
                        .put("lastResumeSeq", 0)
                        .put("completedCount", 1)
                        .putArray("rows")
                        .addObject()
                        .put("rowNo", 2)
                        .put("sourceKey", keyPrefix + stage)
                        .put("resumeSeq", 0)
                        .put("status", "SUCCEEDED")
                        .put(
                                stage.equals("BIKE") ? "bikeNo" : "stationId",
                                stage.equals("BIKE") ? "001-000001" : "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001");
            return root;
        };
        org.mockito.stubbing.Answer<JsonNode> send = call -> {
            JsonNode body = call.getArgument(3);
            String stage = body.path("stage").asString();
            if (stage.equals("BIKE"))
                assertThat(body.path("rows").get(0).path("bikeType").asString()).isEqualTo("STANDARD");
            sent.add(stage);
            var root = json.createObjectNode();
            root.putObject("data")
                    .put("jobId", (String) call.getArgument(0))
                    .put("stage", stage)
                    .put("accepted", true)
                    .put("batchNo", 1);
            return root;
        };
        org.mockito.Mockito.when(station.results(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.eq("STATION"),
                        org.mockito.ArgumentMatchers.isNull()))
                .thenAnswer(read);
        org.mockito.Mockito.when(bike.results(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.eq("BIKE"),
                        org.mockito.ArgumentMatchers.isNull()))
                .thenAnswer(read);
        org.mockito.Mockito.when(station.send(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any()))
                .thenAnswer(send);
        org.mockito.Mockito.when(bike.send(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any()))
                .thenAnswer(send);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"STATION", "BIKE"})
    @DisplayName("F-ITG-01·03·04 R-ITG-02 정정본의 헤더만 있는 단계를 검증한 뒤 호출 없이 건너뛴다")
    void headerCorrection(String empty) throws Exception {
        completeDataset();
        String previous = jdbc.sql("select submission_id from asset_submission where kind='DATASET'")
                .query(String.class)
                .single();
        String path = "001/assets/dataset/SEOUL";
        java.util.Map<String, byte[]> files = new java.util.HashMap<>();
        files.put(
                "STATION",
                ("sourceStationId,stationName,address,latitude,longitude,districtCode,adminDongCode,rackCount\n"
                                + (empty.equals("STATION") ? "" : "newSTATION,00103. 역,서울,37,127,11110,1111051500,3\n"))
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        files.put(
                "BIKE",
                ("sourceBikeId,bikeType,devicePublicKey\n"
                                + (empty.equals("BIKE")
                                        ? ""
                                        : "BIKE,일반,AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAI=\n"))
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var entries = files.entrySet().stream()
                .map(e -> new ReceiveAssets.FileEntry(
                        e.getKey(),
                        e.getKey() + ".csv",
                        e.getValue().length,
                        e.getKey().equals(empty) ? 0 : 1,
                        ReceiveAssets.digest(e.getValue())))
                .toList();
        var req = new ReceiveAssets.Manifest(
                "001",
                "S",
                "SEOUL",
                "SYS",
                "V1",
                "V1",
                "DATASET",
                "V2",
                "DATA",
                manifest.expiresAt(),
                entries,
                previous,
                "proof");
        assertThatThrownBy(() -> assets.execute(
                        new ReceiveAssets.Manifest(
                                "001",
                                "S",
                                "SEOUL",
                                "SYS",
                                "V1",
                                "V1",
                                "DATASET",
                                "V2",
                                "DATA",
                                manifest.expiresAt(),
                                entries),
                        path))
                .isInstanceOf(IllegalArgumentException.class);
        for (var invalid : List.of(
                entries.subList(0, 1),
                entries.stream()
                        .map(e -> new ReceiveAssets.FileEntry(e.kind(), e.name(), e.bytes(), 0, e.sha256()))
                        .toList())) {
            assertThatThrownBy(() -> ReceiveAssets.validate(
                            new ReceiveAssets.Manifest(
                                    "001",
                                    "S",
                                    "SEOUL",
                                    "SYS",
                                    "V1",
                                    "V1",
                                    "DATASET",
                                    "V2",
                                    "DATA",
                                    manifest.expiresAt(),
                                    invalid,
                                    previous,
                                    "proof"),
                            "001"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> ReceiveAssets.validate(req, "002")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assets.execute(
                        new ReceiveAssets.Manifest(
                                "001",
                                "S",
                                "SEOUL",
                                "SYS",
                                "V1",
                                "V1",
                                "DATASET",
                                "V2",
                                "DATA",
                                manifest.expiresAt(),
                                entries,
                                "unknown",
                                "proof"),
                        path))
                .isInstanceOf(IllegalArgumentException.class);
        transactions.executeWithoutResult(t -> {
            String second = assets.execute(req, path);
            var third = new ReceiveAssets.Manifest(
                    "001",
                    "S",
                    "SEOUL",
                    "SYS",
                    "V1",
                    "V1",
                    "DATASET",
                    "V3",
                    "DATA",
                    manifest.expiresAt(),
                    entries,
                    second,
                    "proof3");
            assertThatThrownBy(() -> assets.execute(third, path)).isInstanceOf(IllegalArgumentException.class);
            t.setRollbackOnly();
        });
        for (String outcome : List.of("INVALID", "HELD")) {
            transactions.executeWithoutResult(t -> {
                String second = assets.execute(req, path);
                jdbc.sql("update asset_submission set status=? where submission_id=?")
                        .params(outcome, second)
                        .update();
                if (outcome.equals("HELD"))
                    jdbc.sql(
                                    "update asset_stage set status=case when row_count=0 then 'SKIPPED' else 'FINISHED' end,confirmed_rows=row_count where submission_id=?")
                            .param(second)
                            .update();
                var third = new ReceiveAssets.Manifest(
                        "001",
                        "S",
                        "SEOUL",
                        "SYS",
                        "V1",
                        "V1",
                        "DATASET",
                        "V3",
                        "DATA",
                        manifest.expiresAt(),
                        entries,
                        second,
                        "proof3");
                assertThat(assets.execute(third, path)).isNotBlank();
                t.setRollbackOnly();
            });
        }
        var id = assets.execute(req, path);
        validator.execute(
                id,
                (ref, len) -> files.get(ref.endsWith("BIKE.csv") ? "BIKE" : "STATION"),
                java.util.Set.of("001:11110:1111051500"));
        assertThat(state(id)).isEqualTo("READY");
        org.mockito.Mockito.reset(station, bike);
        datasetReplies(empty.equals("STATION") ? "" : "new");
        tick(id);
        tick(id);
        assertThat(state(id)).isEqualTo("COMPLETE");
        assertThat(jdbc.sql("select status from asset_stage where submission_id=? and kind=? and batch_count=0")
                        .params(id, empty)
                        .query(String.class)
                        .single())
                .isEqualTo("SKIPPED");
        if (empty.equals("BIKE")) org.mockito.Mockito.verifyNoInteractions(bike);
        else org.mockito.Mockito.verifyNoInteractions(station);
    }

    private com.moduta.integration.application.ReceiveAssets.Manifest correction(String previous, String reason) {
        return new com.moduta.integration.application.ReceiveAssets.Manifest(
                "001",
                "CFG",
                "SEOUL",
                "SYS",
                "V1",
                "V1",
                manifest.kind(),
                "V2",
                "B1",
                manifest.expiresAt(),
                manifest.files(),
                previous,
                reason);
    }

    @Test
    @DisplayName("F-ITG-01 E4 정정 근거와 직전 제출을 검증하고 중복 통지에도 한 번만 저장")
    void corrections() {
        prepare();
        String id = assets.execute(manifest, prefix);
        assertThatThrownBy(() -> assets.execute(correction("unknown", "R1"), prefix))
                .hasMessage("정정 대상 불일치");
        assertThatThrownBy(() -> assets.execute(correction(id, ""), prefix)).hasMessage("정정 근거");
        String next = assets.execute(correction(id, "R1"), prefix);
        assertThat(assets.execute(correction(id, "R1"), prefix)).isEqualTo(next);
        assertThatThrownBy(() -> assets.execute(correction(id, "R2"), prefix)).hasMessage("동일 판 내용 충돌");
        assertThat(jdbc.sql("select previous_id from asset_submission where submission_id=? and correction_ref='R1'")
                        .param(next)
                        .query(String.class)
                        .single())
                .isEqualTo(id);
        assertThat(count("asset_stage")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ITG-05 더 최신인 예정 뒤 늦은 적용 확정은 예정과 별도로 한 번만 반영")
    void lateConfirmation() {
        var future = (tools.jackson.databind.node.ObjectNode) state("ACTIVE", 3, 7);
        future.putObject("reservation")
                .put("reservationNo", 7)
                .put("targetStatus", "ENDED")
                .put("effectiveAt", "2099-01-01T00:00:00Z")
                .putObject("flags");
        permission.apply(future);
        for (int i = 0; i < 2; i++)
            assertThat(permission.apply(state("PAUSED", 5, 5))).isEqualTo(-1);
        assertThat(jdbc.sql(
                                "select applied_no=5 and change_no=7 and reservation_no=7 and status='PAUSED' from tenant_state")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(count("tenant_followup where applied_no=5")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ITG-05 EV-TNT-02와 원본 대조가 같은 확정을 받아도 한 번만 예약")
    void eventAndRefresh() {
        prepare();
        var event = new com.moduta.common.event.EventEnvelope(
                java.util.UUID.randomUUID(),
                "EV-TNT-02",
                1,
                java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC),
                "001",
                ((tools.jackson.databind.node.ObjectNode) state("PAUSED", 3, 3))
                        .put("changeType", "APPLY")
                        .put("changeNo", 3));
        listener.handle(event);
        permission.refresh();
        listener.handle(event);
        assertThat(count("tenant_followup")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ITG-01·15 로컬 수신기 재생성 뒤 허용 확인 전에는 제출하지 않고 재통지 한 번만 접수")
    void inboxRecovery(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws java.io.IOException {
        prepare();
        var dir = java.nio.file.Files.createDirectories(root.resolve(prefix + "/V1/B1"));
        byte[] bytes = new byte[12];
        java.nio.file.Files.write(dir.resolve("a.csv"), bytes);
        java.nio.file.Files.writeString(
                dir.resolve("manifest.json"),
                json.writeValueAsString(manifest)
                        .replace("a".repeat(64), com.moduta.integration.application.ReceiveAssets.digest(bytes)));
        org.mockito.Mockito.when(tenant.status("001"))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"))
                .thenReturn(json.readTree(source));
        new com.moduta.integration.infra.LocalAssetInbox(root.toString(), assets, permission, json).poll();
        var restarted = new com.moduta.integration.infra.LocalAssetInbox(root.toString(), assets, permission, json);
        restarted.poll();
        assertThat(count("asset_submission")).isZero();
        assertThat(
                        count(
                                "exception_case where error_class='ITG_INTAKE_DENIED' and notice_reason='UNAVAILABLE' and target_kind='NOTICE'"))
                .isOne();
        refusals.recheck();
        assertThat(count("asset_submission")).isZero();
        restarted.poll();
        restarted.poll();
        assertThat(count("asset_submission")).isOne();
        assertThat(count("exception_case where action_status='RESOLVED'")).isOne();
        org.mockito.Mockito.verify(tenant, org.mockito.Mockito.times(3)).status("001");
    }

    @Test
    @DisplayName("F-ITG-15 유효 기한이 지난 통지는 상태 재점검에서 제외")
    void expiredRefusal() {
        prepare();
        org.mockito.Mockito.when(tenant.status("001")).thenReturn(json.readTree(source.replace("true", "false")));
        assertThatThrownBy(() -> assets.execute(manifest, prefix)).isInstanceOf(IllegalStateException.class);
        jdbc.sql("update exception_case set notice_expires_at=now()-interval '1 minute'")
                .update();
        refusals.recheck();
        org.mockito.Mockito.verify(tenant).status("001");
    }

    @Autowired
    com.moduta.integration.application.RunTenantFollowups followups;

    @Test
    @DisplayName("F-ITG-05 준비 후 허용된 자산은 통지 대기만 해제하고 자동 접수하지 않는다")
    void followupRechecksPermission() {
        prepare();
        var ready = state("READY", 2, 2);
        org.mockito.Mockito.when(tenant.status("001"))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"))
                .thenReturn(json.createObjectNode().set("data", ready));
        assertThatThrownBy(() -> assets.execute(manifest, prefix))
                .isInstanceOf(org.springframework.web.client.ResourceAccessException.class);
        assertThat(assets.waiting(manifest)).isTrue();
        permission.apply(ready);
        followups.execute();
        assertThat(assets.waiting(manifest)).isFalse();
        assertThat(count("asset_submission")).isZero();
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
    }

    @Test
    @DisplayName("F-ITG-14 작업 번호만 있고 미확정 전송이 없으면 종료 대조를 완료한다")
    void jobWithoutPendingRowsIsDone() {
        prepare();
        assets.execute(manifest, prefix);
        jdbc.sql("update asset_submission set job_id='019b38ab-3ec1-7abc-a123-000000000073'")
                .update();
        permission.apply(state("ENDED", 4, 4));
        followups.execute();
        assertThat(count("recovery_task where step_code='CHECK_SENT_ASSETS' and status='CLOSED'"))
                .isOne();

        assertThatThrownBy(() -> permission.lock(4)).isInstanceOf(IllegalStateException.class);
    }

    private void checkRevisions() {
        var numbers = new com.moduta.integration.application.StationNumbers(jdbc, permission);
        jdbc.sql(
                        "insert into conversion(conversion_id,bundle_id,source_version,config_id,source_ref,as_of,region_ref,mapping_version,status) values('c','bundle','v1','S','original',now(),'region','1','READY')")
                .update();
        jdbc.sql("""
 insert into converted_field(field_id,conversion_id,line_no,field_name,source_ref,converted_value,disposition,station_identity_id,effective_at,approved_at)
 select 'rev','c',1,'stationNo','original','777','EXISTING',identity_id,now()-interval '1 day',now()-interval '1 day' from asset_identity where asset_kind='STATION'
 """).update();
        jdbc.sql("update converted_field set effective_at=now()+interval '1 day' where field_id='rev'")
                .update();
        assertThat(numbers.execute().stations().getFirst().stationNo()).isEqualTo("102");
        jdbc.sql("update converted_field set effective_at=now()-interval '1 day' where field_id='rev'")
                .update();
        assertThat(numbers.execute().stations().getFirst().stationNo()).isEqualTo("777");
        jdbc.sql("""
 insert into asset_row(row_id,stage_id,batch_id,line_no,source_key,validated_data,status,assigned_id,result_seq,checked_at)
 select 'dup',stage_id,batch_id,3,'dup',jsonb_build_object('sourceStationId','dup','stationName','777. 중복'),status,'001-0193d4e7-1da0-7fa4-a501-f4c7b1632002',result_seq,checked_at from asset_row where row_id='STATION'
 """).update();
        jdbc.sql("""
 insert into asset_identity(identity_id,source_system_id,asset_kind,legacy_asset_id,moduta_asset_id,valid_from,mapping_version,evidence_ref,row_id)
 select 'dup',source_system_id,'STATION','dup','001-0193d4e7-1da0-7fa4-a501-f4c7b1632002',now(),mapping_version,'dup','dup' from asset_identity where asset_kind='STATION'
 """).update();
        assertThat(numbers.execute().stations())
                .hasSize(2)
                .allSatisfy(r -> assertThat(r.stationNo()).isNull());
        jdbc.sql("update asset_identity set valid_until=clock_timestamp() where identity_id='dup'")
                .update();
    }

    @Autowired
    com.moduta.integration.application.ValidateAssets validator;

    @Test
    @DisplayName("F-ITG-03 접수한 비콘의 검증 결과와 반영 대기를 같이 저장하고 중복 검증을 건너뛴다")
    void validated() throws Exception {
        prepare();
        String id = assets.execute(manifest, prefix);
        byte[] file = "beaconId\n001-B1".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        jdbc.sql("update asset_stage set file_hash=?,file_bytes=? where submission_id=?")
                .params(ReceiveAssets.digest(file), file.length, id)
                .update();
        validator.execute(id, (ref, length) -> file, java.util.Set.of());
        validator.execute(
                id,
                (ref, length) -> {
                    throw new AssertionError();
                },
                java.util.Set.of());
        assertThat(jdbc.sql("select status from asset_submission where submission_id=?")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo("READY");
        assertThat(jdbc.sql("select source_key from asset_row")
                        .query(String.class)
                        .single())
                .isEqualTo("001-B1");
    }

    @Test
    @DisplayName("F-ITG-03 손상된 자료는 검증 실패하고 잘못된 입력은 저장하지 않는다")
    void rejectedFile() throws Exception {
        prepare();
        String id = assets.execute(manifest, prefix);
        byte[] file = "beaconId\n000-B1".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        jdbc.sql("update asset_stage set file_hash=?,file_bytes=? where submission_id=?")
                .params(ReceiveAssets.digest(file), file.length, id)
                .update();
        validator.execute(id, (ref, length) -> file, java.util.Set.of());
        assertThat(jdbc.sql("select status from asset_submission where submission_id=?")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo("INVALID");
        assertThat(jdbc.sql("select reason_code from asset_row where validated_data is null")
                        .query(String.class)
                        .single())
                .isEqualTo("REGION");
    }

    @Test
    @DisplayName("F-ITG-03 파일 읽기 재시도 한도")
    void retryLimit() throws Exception {
        prepare();
        String id = assets.execute(manifest, prefix);
        for (int i = 0; i < 11; i++) {
            jdbc.sql("update asset_submission set next_attempt_at=now() where submission_id=?")
                    .param(id)
                    .update();
            org.junit.jupiter.api.Assertions.assertThrows(
                    java.io.IOException.class,
                    () -> validator.execute(
                            id,
                            (r, l) -> {
                                throw new java.io.IOException();
                            },
                            java.util.Set.of()));
        }
        assertThat(jdbc.sql("select status from asset_submission where read_failures=11 and next_attempt_at is null")
                        .query(String.class)
                        .single())
                .isEqualTo("INVALID");
        assertThat(jdbc.sql("select error_class from exception_case where target_ref=?")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo("ITG_FILE_READ_FAILED");
        validator.execute(
                id,
                (r, l) -> {
                    throw new AssertionError();
                },
                java.util.Set.of());
    }

    @Test
    @DisplayName("F-ITG-03 재선점한 검증만 저장하고 이전 실행의 늦은 오류는 무시한다")
    void lateRead() throws Exception {
        prepare();
        String id = assets.execute(manifest, prefix);
        byte[] file = "beaconId\n001-B1".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        jdbc.sql("update asset_stage set file_hash=?,file_bytes=? where submission_id=?")
                .params(ReceiveAssets.digest(file), file.length, id)
                .update();
        org.junit.jupiter.api.Assertions.assertThrows(
                java.io.IOException.class,
                () -> validator.execute(
                        id,
                        (ref, len) -> {
                            jdbc.sql("update asset_submission set next_attempt_at=now() where submission_id=?")
                                    .param(id)
                                    .update();
                            validator.execute(id, (r, l) -> file, java.util.Set.of());
                            throw new java.io.IOException();
                        },
                        java.util.Set.of()));
        assertThat(jdbc.sql("select status from asset_submission where read_failures=0")
                        .query(String.class)
                        .single())
                .isEqualTo("READY");
    }

    private String exhaustedBeacon() {
        String id = prepareBeacon();
        jdbc.sql("update asset_submission set status='HELD',job_id='job',next_attempt_at=now()")
                .update();
        jdbc.sql("update asset_stage set timeout_count=11").update();
        replies(new java.util.concurrent.atomic.AtomicInteger());
        org.mockito.Mockito.clearInvocations(tenant);
        return id;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    @DisplayName("F-ITG-15 Tenant 무응답과 등록 불가이면 미접수 보류 유지")
    void tenantRecheck(boolean timeout) {
        String id = exhaustedBeacon();
        if (timeout) when(tenant.status("001")).thenThrow(new ResourceAccessException("timeout"));
        else
            when(tenant.status("001"))
                    .thenReturn(json.readTree(source.replace("true", "false").replace(":3,", ":4,")));
        assertThatThrownBy(() -> applyAssets.execute(id))
                .isInstanceOf(timeout ? ResourceAccessException.class : IllegalStateException.class);
        org.mockito.Mockito.verify(tenant).status("001");
        assertThat(state(id)).isEqualTo("HELD");
        org.mockito.Mockito.verify(station, org.mockito.Mockito.never())
                .send(anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("F-ITG-15 운영 종료 뒤 무응답은 누적하지 않고 한 시간 후 대조")
    void terminatedTimeout() {
        String id = prepareBeacon();
        jdbc.sql("update asset_submission set status='APPLYING',job_id='job',next_attempt_at=now()")
                .update();
        jdbc.sql("update asset_stage set timeout_count=10").update();
        jdbc.sql(
                        "insert into asset_batch(batch_id,stage_id,batch_no,row_count,payload_hash,sent_at) select 'sent',stage_id,1,1,repeat('a',64),now() from asset_stage where submission_id=?")
                .param(id)
                .update();
        jdbc.sql("update asset_row set status='PENDING',batch_id='sent' where row_id='r'")
                .update();
        replies(new java.util.concurrent.atomic.AtomicInteger());
        jdbc.sql("update tenant_state set status='ENDED'").update();
        org.mockito.Mockito.doThrow(new ResourceAccessException("timeout"))
                .when(station)
                .results(anyString(), anyString(), isNull());
        assertThatThrownBy(() -> applyAssets.execute(id)).isInstanceOf(ResourceAccessException.class);
        assertThat(count("asset_stage where timeout_count=10")).isOne();
        assertThat(
                        count(
                                "asset_submission where next_attempt_at between now()+interval '3590 seconds' and now()+interval '1 hour'"))
                .isOne();
    }

    @Test
    @DisplayName("F-ITG-15 일부 미접수 묶음만 보내며 실행이 겹쳐도 한 번만 보낸다")
    void concurrentMissingBatch() throws Exception {
        String id = exhaustedBeacon();
        jdbc.sql("update asset_stage set row_count=5001").update();
        jdbc.sql(
                        "insert into asset_row(row_id,stage_id,line_no,source_key,validated_data,status) select 'row'||n,stage_id,n,'001-B'||n,'{}','VALID' from asset_stage cross join generate_series(3,5002) n")
                .update();
        var page = json.createObjectNode();
        page.putObject("data")
                .put("stage", "BEACON")
                .put("jobId", "job")
                .put("status", "RECEIVING")
                .put("writesBlocked", false)
                .putArray("missingBatchNos")
                .add(2);
        org.mockito.Mockito.doReturn(page).when(station).results(anyString(), anyString(), isNull());
        applyAssets.execute(id);
        assertThat(state(id)).isEqualTo("APPLYING");
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        when(station.send(anyString(), anyString(), anyString(), any())).thenAnswer(i -> {
            entered.countDown();
            assertThat(release.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var ack = json.createObjectNode();
            ack.putObject("data")
                    .put("jobId", "job")
                    .put("stage", "BEACON")
                    .put("batchNo", 2)
                    .put("accepted", true);
            return ack;
        });
        var first = java.util.concurrent.CompletableFuture.runAsync(() -> applyAssets.execute(id));
        try {
            assertThat(entered.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            applyAssets.execute(id);
        } finally {
            release.countDown();
        }
        first.get(20, java.util.concurrent.TimeUnit.SECONDS);
        org.mockito.Mockito.verify(station)
                .send(anyString(), anyString(), org.mockito.ArgumentMatchers.eq("job:BEACON:batch:2"), any());
        assertThat(count("asset_batch where accepted_at is not null")).isOne();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "BLOCKED,BEACON",
        "NOT_RECEIVED,BEACON",
        "BLOCKED,BIKE",
        "NOT_RECEIVED,BIKE"
    })
    @DisplayName("F-ITG-14 실제 종료와 단계 미등록이 확인된 경우에만 보낸 행을 확정하고 조회를 멈춘다")
    void unregisteredStage(String status, String kind) {
        String id = prepareBeacon();
        jdbc.sql("update asset_submission set job_id='job',status='APPLYING' where submission_id=?")
                .param(id)
                .update();
        jdbc.sql("update asset_stage set kind=?,row_count=2,batch_count=2 where submission_id=?")
                .params(kind, id)
                .update();
        jdbc.sql(
                        "insert into asset_batch(batch_id,stage_id,batch_no,row_count,payload_hash,sent_at) select 'sent',stage_id,1,1,repeat('a',64),now() from asset_stage where submission_id=?")
                .param(id)
                .update();
        jdbc.sql("update asset_row set status='PENDING',batch_id='sent' where row_id='r'")
                .update();
        jdbc.sql(
                        "insert into asset_row(row_id,stage_id,line_no,source_key,validated_data,status) select 'notSent',stage_id,3,'001-B2','{}','VALID' from asset_stage where submission_id=?")
                .param(id)
                .update();
        var reply = json.createObjectNode();
        reply.putObject("page").putNull("nextCursor");
        var data = reply.putObject("data")
                .put("jobId", "job")
                .put("stage", kind)
                .put("status", status)
                .put("writesBlocked", true)
                .put("completedCount", 0)
                .put("stageNotRegistered", true)
                .put("inFlightWrites", 0);
        data.putArray("rows");
        data.putArray("missingBatchNos").add(2);
        if (status.equals("BLOCKED")) data.put("lastResumeSeq", 0);
        if (kind.equals("BIKE"))
            org.mockito.Mockito.when(bike.results("job", kind, null)).thenReturn(reply);
        else org.mockito.Mockito.when(station.results("job", kind, null)).thenReturn(reply);
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        jdbc.sql("update tenant_state set status='ENDED'").update();
        data.putNull("inFlightWrites");
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        data.put("inFlightWrites", 1);
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        data.put("inFlightWrites", 0).put("stageNotRegistered", false);
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        assertThat(count("asset_row where status='NOT_REGISTERED'")).isZero();
        data.put("stageNotRegistered", true);
        jdbc.sql(
                        "update asset_row set status='SUCCESS',batch_id='sent',assigned_id='001-000001',result_seq=0,checked_at=now() where row_id='notSent'")
                .update();
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        assertThat(count("asset_row where status='SUCCESS'")).isOne();
        assertThat(count("exception_case where error_class='ITG_ASSET_RESULT_CONFLICT' and action_status='NEEDED'"))
                .isOne();
        assertThat(state(id)).isEqualTo("HELD");
        tick(id);
        assertThat(count("asset_row where status='SUCCESS'")).isOne();
        // 담당자가 원본을 확인하고 해당 범위를 다시 대조하도록 승인한 경우
        jdbc.sql("update exception_case set action_status='RESOLVED', required_evidence=null,resolved_at=now()")
                .update();
        assertThat(count("asset_submission where status='HELD' and next_attempt_at is not null"))
                .isOne();

        jdbc.sql(
                        "update asset_row set status='VALID',batch_id=null,assigned_id=null,result_seq=null,checked_at=null where row_id='notSent'")
                .update();
        applyAssets.execute(id);
        tick(id);
        assertThat(state(id)).isEqualTo("HELD");
        assertThat(count("asset_row where row_id='r' and status='NOT_REGISTERED' and final_proof='job'"))
                .isOne();
        assertThat(count("asset_row where row_id='notSent' and status='VALID' and final_proof is null"))
                .isOne();
        assertThat(count("asset_stage where status='FINISHED' and confirmed_rows=1 and next_check_at is null"))
                .isOne();
        assertThat(count("asset_batch where accepted_at is not null")).isZero();
        assertThat(count("exception_case where target_ref='r' and error_class='ITG_ASSET_PAUSED'"))
                .isOne();
        if (kind.equals("BIKE"))
            org.mockito.Mockito.verify(bike, org.mockito.Mockito.times(6)).results("job", kind, null);
        else org.mockito.Mockito.verify(station, org.mockito.Mockito.times(6)).results("job", kind, null);
    }

    @Test
    @DisplayName("F-ITG-14 전송 전 운영 종료는 단계와 원본 행을 그대로 둔다")
    void untouchedStage() {
        var id = prepareBeacon();
        permission.apply(state("ENDED", 4, 4));
        tick(id);
        assertThat(state(id)).isEqualTo("HELD");
        assertThat(count("asset_stage where status='WAITING'")).isOne();
        assertThat(count("asset_row where status='VALID'")).isOne();
    }

    @Test
    @DisplayName("F-ITG-14 자전거 재개 근거를 나눠 받아도 모든 행을 대조한 뒤에만 종료 후속 작업을 닫는다")
    void partialBikeEvidence() {
        var id = prepareBeacon();
        jdbc.sql("update asset_submission set job_id='job',status='APPLYING'").update();
        jdbc.sql(
                        "update asset_stage set kind='BIKE',row_count=2,last_seq=1,confirmed_rows=0,status='PROCESSING',next_check_at=now()")
                .update();
        jdbc.sql(
                        "insert into asset_batch(batch_id,stage_id,batch_no,row_count,payload_hash,sent_at) select 'batch',stage_id,1,2,repeat('a',64),now() from asset_stage")
                .update();
        jdbc.sql(
                        "insert into asset_row(row_id,stage_id,line_no,source_key,validated_data,status) select 'second',stage_id,3,'001-B2','{}','VALID' from asset_stage")
                .update();
        jdbc.sql("update asset_row set batch_id='batch',status='UNKNOWN'").update();
        jdbc.sql(
                        "insert into asset_resume(row_count,resume_id,submission_id,stage_id,resume_seq,row_set_hash,reason_ref,requested_at) select 2,'resume',submission_id,stage_id,1,repeat('a',64),'proof',now() from asset_stage")
                .update();
        jdbc.sql(
                        "insert into asset_resume_row(stage_id,resume_id,row_id) select stage_id,'resume',row_id from asset_row")
                .update();
        permission.apply(state("ENDED", 4, 4));
        var page = json.createObjectNode();
        page.putObject("page").putNull("nextCursor");
        var rows = page.putObject("data")
                .put("jobId", "job")
                .put("stage", "BIKE")
                .put("status", "BLOCKED")
                .put("writesBlocked", true)
                .put("inFlightWrites", 0)
                .put("lastResumeSeq", 0)
                .putArray("rows");
        for (int i = 1; i <= 2; i++)
            rows.addObject()
                    .put("rowNo", i + 1)
                    .put("sourceKey", "001-B" + i)
                    .put("status", "FAILED")
                    .put("notRegistered", i == 1);
        org.mockito.Mockito.when(bike.results("job", "BIKE", null)).thenReturn(page);
        tick(id);
        followups.execute();
        assertThat(count("asset_resume_row where confirmed_at is null")).isOne();
        assertThat(count("recovery_task where step_code='CHECK_SENT_ASSETS' and status='WAITING'"))
                .isOne();
        ((tools.jackson.databind.node.ObjectNode) rows.path(1)).put("notRegistered", true);
        var row = (tools.jackson.databind.node.ObjectNode) rows.path(1);
        var firstRow = rows.path(0);
        rows.remove(0);
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        assertThat(count("exception_case where error_class='ITG_ASSET_RESULT_CONFLICT'"))
                .isZero();
        assertThat(count("asset_submission where next_attempt_at is not null")).isOne();
        rows.insert(0, firstRow);
        rows.remove(1);
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        assertThat(count("exception_case where error_class='ITG_ASSET_RESULT_CONFLICT'"))
                .isZero();
        assertThat(count("asset_submission where next_attempt_at is not null")).isOne();
        rows.add(row);
        row.put("sourceKey", "wrong");
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        assertThat(count("exception_case where error_class='ITG_ASSET_RESULT_CONFLICT' and resolved_at is null"))
                .isOne();
        String conflict = jdbc.sql(
                        "select exception_id from exception_case where error_class='ITG_ASSET_RESULT_CONFLICT'")
                .query(String.class)
                .single();
        var root = new com.moduta.common.web.user.CurrentUser(
                "root", com.moduta.common.core.user.UserRole.ROOT, null, null, null, null, null, null);
        var evidence = new com.moduta.integration.api.admin.AssetConflictController.Evidence("record1");
        var citizen = new com.moduta.common.web.user.CurrentUser(
                "citizen", com.moduta.common.core.user.UserRole.CITIZEN, null, null, null, null, null, null);
        assertThatThrownBy(() -> resolution.resolve(citizen, "001", conflict, evidence))
                .isInstanceOf(com.moduta.common.core.error.BusinessException.class);

        assertThatThrownBy(() -> resolution.resolve(root, "002", conflict, evidence))
                .isInstanceOf(com.moduta.common.core.error.BusinessException.class);
        transactions.executeWithoutResult(t -> {
            jdbc.sql(
                            "update exception_case set action_status='CLOSED',required_evidence=null,resolved_at=now() where exception_id=?")
                    .param(conflict)
                    .update();
            assertThat(count("asset_submission where next_attempt_at is not null"))
                    .isZero();
            t.setRollbackOnly();
        });
        transactions.executeWithoutResult(t -> {
            jdbc.sql("""
insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,file_kind,action_status,required_evidence,is_correction,opened_at)
select 'another',target_kind,target_ref,stage_code,repeat('f',64),error_class,file_kind,'NEEDED','SERVICE_RECORD',false,now()
from exception_case where exception_id=?
""").param(conflict).update();
            jdbc.sql(
                            "update exception_case set action_status='CLOSED',required_evidence=null,resolved_at=now() where exception_id=?")
                    .param(conflict)
                    .update();
            assertThatThrownBy(() -> resolution.resolve(root, "001", "another", evidence))
                    .isInstanceOf(com.moduta.common.core.error.BusinessException.class);
            assertThat(count("exception_case where exception_id='another' and action_status='NEEDED'"))
                    .isOne();
            assertThat(count("asset_submission where next_attempt_at is not null"))
                    .isZero();
            t.setRollbackOnly();
        });
        transactions.executeWithoutResult(t -> {
            jdbc.sql("""
insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,file_kind,action_status,required_evidence,is_correction,opened_at)
select 'another',target_kind,target_ref,stage_code,repeat('f',64),error_class,file_kind,'NEEDED','SERVICE_RECORD',false,now()
from exception_case where exception_id=?
""").param(conflict).update();
            resolution.resolve(root, "001", "another", evidence);
            assertThat(count("asset_submission where next_attempt_at is not null"))
                    .isZero();
            resolution.resolve(root, "001", conflict, evidence);
            assertThat(count("asset_submission where next_attempt_at is not null"))
                    .isOne();
            t.setRollbackOnly();
        });
        assertThat(count("asset_submission where next_attempt_at is not null")).isZero();
        resolution.resolve(root, "001", conflict, evidence);
        resolution.resolve(root, "001", conflict, evidence);
        assertThat(count("recovery_history where actor_id='root'")).isOne();
        row.put("sourceKey", "001-B2");
        applyAssets.execute(id);

        jdbc.sql("update recovery_task set next_attempt_at=now() where step_code='CHECK_SENT_ASSETS'")
                .update();
        followups.execute();
        assertThat(count("asset_stage where status='FINISHED' and confirmed_rows=2"))
                .isOne();
        assertThat(count("recovery_task where step_code='CHECK_SENT_ASSETS' and status='CLOSED'"))
                .isOne();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"seq", "job", "stage"})
    @DisplayName("F-ITG-14 E2 보낸 순번보다 큰 결과는 원본을 유지하고 담당자 확인 전 재조회하지 않는다")
    void unexpectedResumeSequence(String mismatch) {
        String id = prepareBeacon();
        jdbc.sql("update tenant_state set status='ENDED'").update();
        jdbc.sql("update asset_submission set job_id='job',status='APPLYING'").update();
        jdbc.sql(
                        "insert into asset_batch(batch_id,stage_id,batch_no,row_count,payload_hash,sent_at) select 'sent',stage_id,1,1,repeat('a',64),now() from asset_stage")
                .update();
        jdbc.sql("update asset_row set status='PENDING',batch_id='sent'").update();
        var reply = json.createObjectNode();
        reply.putObject("data")
                .put("jobId", mismatch.equals("job") ? "other" : "job")
                .put("stage", mismatch.equals("stage") ? "other" : "BEACON")
                .put("status", "BLOCKED")
                .put("lastResumeSeq", mismatch.equals("seq") ? 1 : 0);
        org.mockito.Mockito.when(station.results("job", "BEACON", null)).thenReturn(reply);
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        tick(id);
        assertThat(count("asset_submission where status='HELD' and next_attempt_at is null"))
                .isOne();
        assertThat(count("exception_case where error_class='ITG_ASSET_RESULT_CONFLICT'"))
                .isOne();
        assertThat(count("asset_row where status='PENDING'")).isOne();
        org.mockito.Mockito.verify(station).results("job", "BEACON", null);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"1,0,false", "1,1,false", "0,0,true"})
    void contradictorySuccess(int pageSeq, int rowSeq, boolean changed) {
        String id = prepareBeacon();
        jdbc.sql("update tenant_state set status='ENDED'").update();
        jdbc.sql("update asset_submission set job_id='job',status='APPLYING'").update();
        jdbc.sql("update asset_stage set kind='STATION',row_count=2,last_seq=1").update();
        jdbc.sql(
                        "insert into asset_batch(batch_id,stage_id,batch_no,row_count,payload_hash,sent_at) select 'sent',stage_id,1,2,repeat('a',64),now() from asset_stage")
                .update();
        jdbc.sql(
                        "update asset_row set status='SUCCESS',batch_id='sent',assigned_id='001-000001',result_seq=1,checked_at=now()")
                .update();
        jdbc.sql(
                        "insert into asset_row(row_id,stage_id,line_no,source_key,validated_data,status,batch_id) select 'p',stage_id,3,'s2','{}','PENDING','sent' from asset_stage")
                .update();
        var page = json.createObjectNode();
        page.putObject("page").putNull("nextCursor");
        var data = page.putObject("data")
                .put("jobId", "job")
                .put("stage", "STATION")
                .put("status", "BLOCKED")
                .put("writesBlocked", true)
                .put("inFlightWrites", 0)
                .put("completedCount", 2)
                .put("lastResumeSeq", pageSeq);
        var rows = data.putArray("rows");
        var row = rows.addObject().put("rowNo", 2).put("sourceKey", "001-B1").put("resumeSeq", rowSeq);
        if (changed) row.put("status", "SUCCEEDED").put("stationId", "001-000009");
        else row.put("status", "NOT_REGISTERED").put("notRegistered", true);
        rows.addObject()
                .put("rowNo", 3)
                .put("sourceKey", "s2")
                .put("resumeSeq", pageSeq)
                .put("status", "NOT_REGISTERED")
                .put("notRegistered", true);
        org.mockito.Mockito.when(station.results("job", "STATION", null)).thenReturn(page);
        assertThatThrownBy(() -> tick(id)).isInstanceOf(IllegalStateException.class);
        assertThat(count("exception_case where error_class='ITG_ASSET_RESULT_CONFLICT' and line_no=2"))
                .isOne();
        assertThat(count("asset_row where status='SUCCESS' and assigned_id='001-000001'"))
                .isOne();
        assertThat(count("asset_row where status='PENDING'")).isOne();
        assertThat(state(id)).isEqualTo("HELD");
    }

    @Autowired
    com.moduta.integration.application.ConvertStations conversion;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"ok", "missing", "private", "other", "late", "pending", "both"})
    @DisplayName("F-ITG-06·13·15 지정 자료를 두 번 읽어도 완전한 신규 묶음만 한 번 접수한다")
    void publicInbox(String mode, @org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        prepare();
        jdbc.sql("""
insert into source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,mapping_version,location_ref,valid_from,is_number_reused)
select kind,'SEOUL','SYS',kind,'V1','V1','001/assets/dataset/SEOUL',now()-interval '1 day',false from (values ('PUBLIC'),('DATASET')) as kinds(kind)
""").update();
        var dir = java.nio.file.Files.createDirectories(root.resolve("001/assets/dataset/SEOUL/V1/B1"));
        var src = new com.moduta.integration.application.ConvertStations.Source(
                "PUBLIC", "file", "V1", "B1", java.time.OffsetDateTime.parse("2026-01-01T00:00:00Z"), "proof", "V1");
        var raw = java.util.Map.of(
                "stationId",
                "0012",
                "stationName",
                "대전전화국 앞",
                "stationLatitude",
                "37",
                "stationLongitude",
                "127.3016789012345",
                "address",
                "서울");
        var complete = new com.moduta.integration.application.PublicStations.Input(
                "1100000000",
                "SEOUL",
                raw,
                java.util.Map.of("districtCode", "11110", "adminDongCode", "1111010100", "rackCount", "20"),
                false);
        var rows = new java.util.ArrayList<>(List.of(complete));
        if (List.of("missing", "private", "other").contains(mode))
            rows.add(new com.moduta.integration.application.PublicStations.Input(
                    mode.equals("other") ? "3000000000" : "1100000000",
                    "SEOUL",
                    java.util.Map.of(
                            "stationId", "0022", "stationName", mode.equals("private") ? "010-1111-2222" : "2. 역"),
                    java.util.Map.of(),
                    false));
        var dataset = new ReceiveAssets.Manifest(
                "001", "DATASET", "SEOUL", "SYS", "V1", "V1", "DATASET", "V1", "B1", manifest.expiresAt(), List.of());
        var notice = new com.moduta.integration.infra.PublicStationInbox.Notice(src, rows, dataset);
        java.nio.file.Files.writeString(
                dir.resolve("bike.csv"),
                "\uFEFFsourceBikeId,bikeType,devicePublicKey\nB1,일반,"
                        + java.util.Base64.getEncoder().encodeToString(new byte[32]));
        java.nio.file.Files.write(dir.resolve("public.json"), json.writeValueAsBytes(notice));
        var inbox = new com.moduta.integration.infra.PublicStationInbox(
                root.toString(), "001:11110:1111010100", conversion, assets, permission, json, jdbc);
        var empty = new com.moduta.integration.infra.PublicStationInbox(
                root.toString(), "", conversion, assets, permission, json, jdbc);
        empty.poll();
        assertThat(count("conversion")).isZero();
        if (mode.equals("late")) {
            var bikePath = dir.resolve("bike.csv");
            var contents = java.nio.file.Files.readAllBytes(bikePath);
            java.nio.file.Files.delete(bikePath);
            inbox.poll();
            assertThat(count("conversion")).isOne();
            jdbc.sql(
                            "insert into asset_identity(identity_id,source_system_id,asset_kind,legacy_asset_id,moduta_asset_id,valid_from,mapping_version,evidence_ref) values('registered','SYS','STATION','0012','station',now(),'V1','proof')")
                    .update();
            java.nio.file.Files.write(bikePath, contents);
            inbox.poll();
            assertThat(count("asset_submission")).isZero();
            return;
        }
        if (mode.equals("pending") || mode.equals("both")) {
            if (mode.equals("pending")) inbox.poll();
            var next = java.nio.file.Files.createDirectories(root.resolve("001/assets/dataset/SEOUL/V2/B2"));
            java.nio.file.Files.copy(dir.resolve("bike.csv"), next.resolve("bike.csv"));
            var updated = json.createObjectNode();
            updated.set(
                    "source",
                    json.valueToTree(new com.moduta.integration.application.ConvertStations.Source(
                            "PUBLIC", "file-v2", "V2", "B2", src.observed().plusDays(1), "proof", "V1")));
            updated.set(
                    "dataset",
                    json.valueToTree(new ReceiveAssets.Manifest(
                            "001",
                            "DATASET",
                            "SEOUL",
                            "SYS",
                            "V1",
                            "V1",
                            "DATASET",
                            "V2",
                            "B2",
                            manifest.expiresAt(),
                            List.of())));
            updated.set("rows", json.valueToTree(rows));
            java.nio.file.Files.writeString(
                    next.resolve("public.json"),
                    json.writeValueAsString(updated).replace("대전전화국 앞", "변경명"));
            inbox.poll();
            assertThat(count("asset_submission")).isOne();
            assertThat(count("conversion where submission_id is not null")).isOne();
            assertThat(jdbc.sql("select bundle_id from asset_submission")
                            .query(String.class)
                            .single())
                    .isEqualTo(mode.equals("both") ? "B2" : "B1");
            return;
        }
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Boolean> work = () -> {
                inbox.poll();
                return true;
            };
            var first = pool.submit(work);
            var second = pool.submit(work);
            first.get();
            second.get();
        }
        inbox.poll();
        assertThat(count("asset_submission")).isEqualTo(mode.equals("ok") ? 1 : 0);
        assertThat(java.nio.file.Files.exists(dir.resolve("station.csv"))).isEqualTo(mode.equals("ok"));
        assertThat(count("conversion")).isEqualTo(mode.equals("private") ? 0 : 1);
        if (!mode.equals("private"))
            assertThat(conversion
                            .find(jdbc.sql("select conversion_id from conversion")
                                    .query(String.class)
                                    .single())
                            .bundle())
                    .isEqualTo("B1");
    }

    @Test
    @DisplayName("F-ITG-05 활성 전환 시 일반 반영만 미반영 건을 보내고 무응답 뒤 기존 작업 결과로 보충을 마친다")
    void assetScheduleRecovery() {
        var id = prepareBeacon();
        var active = state("ACTIVE", 4, 4);
        org.mockito.Mockito.doReturn(json.createObjectNode().set("data", active))
                .when(tenant)
                .status("001");
        permission.apply(active);
        var step = new java.util.concurrent.atomic.AtomicInteger();
        replies(step);
        when(station.send(anyString(), anyString(), anyString(), any())).thenThrow(new ResourceAccessException("lost"));
        var schedule = new com.moduta.integration.infra.AssetApplySchedule(jdbc, applyAssets);
        followups.execute();
        org.mockito.Mockito.verifyNoInteractions(station);
        schedule.execute();
        assertThat(state(id)).isEqualTo("APPLYING");
        assertThat(count("asset_submission where next_attempt_at>now()")).isOne();
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
        step.set(1);
        dueFill();
        schedule.execute();
        assertThat(state(id)).isEqualTo("APPLYING");
        jdbc.sql("update asset_submission set next_attempt_at=now()").update();
        dueFill();
        schedule.execute();
        assertThat(state(id)).isEqualTo("COMPLETE");
        dueFill();
        assertThat(count("tenant_followup where task='FILL_MISSING' and completed_at is not null"))
                .isOne();
        org.mockito.Mockito.verify(station).send(anyString(), anyString(), anyString(), any());
    }

    private void dueFill() {
        jdbc.sql("update recovery_task set next_attempt_at=now() where step_code='FILL_MISSING' and status='WAITING'")
                .update();
        followups.execute();
    }

    @Test
    @DisplayName("F-ITG-05 준비 대조는 누락 자료를 기다리고 활성 보충은 완료 건을 다시 보내지 않는다")
    void assetScopeReconciliation() {
        var id = prepareBeacon();
        var ready = state("READY", 4, 4);
        org.mockito.Mockito.doReturn(json.createObjectNode().set("data", ready))
                .when(tenant)
                .status("001");
        permission.apply(ready);
        followups.execute();
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
        var step = new java.util.concurrent.atomic.AtomicInteger();
        replies(step);
        when(station.send(anyString(), anyString(), anyString(), any())).thenThrow(new ResourceAccessException("lost"));
        assertThatThrownBy(() -> tick(id)).isInstanceOf(ResourceAccessException.class);
        step.set(1);
        tick(id);
        assertThat(state(id)).isEqualTo("COMPLETE");
        jdbc.sql(
                        "insert into source_config(config_id,legacy_org_id,source_system_id,data_kind,format_version,mapping_version,location_ref,valid_from,is_number_reused) values('M','SEOUL','SYS','MAPPING','V1','V1','001/assets/mapping/SEOUL',now()-interval '1 day',false)")
                .update();
        jdbc.sql("update recovery_task set next_attempt_at=now() where step_code='CHECK_ASSETS'")
                .update();
        followups.execute();
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
        jdbc.sql("update source_config set valid_until=now() where config_id='M'")
                .update();
        jdbc.sql("update recovery_task set next_attempt_at=now() where step_code='CHECK_ASSETS'")
                .update();
        followups.execute();
        assertThat(count("tenant_followup where task='CHECK_ASSETS' and completed_at is not null"))
                .isOne();
        var active = state("ACTIVE", 5, 5);
        org.mockito.Mockito.doReturn(json.createObjectNode().set("data", active))
                .when(tenant)
                .status("001");
        permission.apply(active);
        followups.execute();
        followups.execute();
        assertThat(count("tenant_followup where task='FILL_MISSING' and completed_at is not null"))
                .isOne();
        org.mockito.Mockito.verify(station).send(anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("F-ITG-05 대조 직전 적용 번호가 바뀌면 이전 활성 예약에서 등록을 보내지 않는다")
    void assetActivationChanged() {
        prepareBeacon();
        var active = state("ACTIVE", 4, 4);
        org.mockito.Mockito.doReturn(json.createObjectNode().set("data", active))
                .when(tenant)
                .status("001");
        permission.apply(active);
        org.mockito.Mockito.doReturn(json.createObjectNode().set("data", state("PAUSED", 5, 5)))
                .when(tenant)
                .status("001");
        followups.execute();
        org.mockito.Mockito.verifyNoInteractions(station);
        assertThat(count("tenant_state where applied_no=5")).isOne();
        assertThat(count("asset_batch")).isZero();
        org.mockito.Mockito.verify(station, org.mockito.Mockito.never())
                .send(anyString(), anyString(), anyString(), any());
        dueFill();
        assertThat(count("recovery_task where step_code='FILL_MISSING' and status='CLOSED'"))
                .isOne();
        assertThat(count("tenant_followup where task='FILL_MISSING' and completed_at is not null"))
                .isZero();
    }

    @Test
    @DisplayName("F-ITG-06 타 지역 설정과 수동 보류는 활성 보충에서 제외한다")
    void assetIneligible() {
        prepareBeacon();
        var active = state("ACTIVE", 4, 4);
        org.mockito.Mockito.doReturn(json.createObjectNode().set("data", active))
                .when(tenant)
                .status("001");
        permission.apply(active);
        jdbc.sql("update source_config set location_ref='002/assets/beacon/SEOUL'")
                .update();
        followups.execute();
        jdbc.sql("update source_config set location_ref='001/assets/beacon/SEOUL'")
                .update();
        jdbc.sql("update asset_submission set status='HELD',next_attempt_at=null")
                .update();
        dueFill();
        org.mockito.Mockito.verifyNoInteractions(station, bike);
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
    }

    @Test
    @DisplayName("F-ITG-05·04 설정 만료 뒤에도 이전 판의 처리 중인 제출과 정정되지 않은 실패 행을 대조한다")
    void assetCorrectionCoverage() {
        String first = seedCorrection("BEACON");
        var active = state("ACTIVE", 4, 4);
        org.mockito.Mockito.doReturn(json.createObjectNode().set("data", active))
                .when(tenant)
                .status("001");
        permission.apply(active);
        followups.execute();
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
        jdbc.sql("update asset_submission set status='HELD' where submission_id=?")
                .param(first)
                .update();
        dueFill();
        assertThat(count("tenant_followup where completed_at is not null")).isZero();
        jdbc.sql("update asset_row set source_key='001-B1',assigned_id='001-B1' where row_id='fixed'")
                .update();
        dueFill();
        assertThat(count("tenant_followup where task='FILL_MISSING' and completed_at is not null"))
                .isOne();
        org.mockito.Mockito.verifyNoInteractions(station, bike);
    }

    private String seedCorrection(String kind) {
        String first = prepareAsset(kind);
        String second = assets.execute(correction(first, "R1"), prefix);
        jdbc.sql("update asset_submission set status='APPLYING',job_id='job1' where submission_id=?")
                .param(first)
                .update();
        jdbc.sql("update asset_submission set status='COMPLETE',job_id='job2' where submission_id=?")
                .param(second)
                .update();
        jdbc.sql("update asset_stage set status='FINISHED',confirmed_rows=row_count")
                .update();
        jdbc.sql(
                        "insert into asset_batch(batch_id,stage_id,batch_no,row_count,payload_hash,sent_at) select submission_id,stage_id,1,1,repeat('a',64),now() from asset_stage")
                .update();
        jdbc.sql(
                        "update asset_row set status='FAILED',reason_code='STN_BEACON_UNAVAILABLE',result_seq=0,checked_at=now(),batch_id=?")
                .param(first)
                .update();
        jdbc.sql("""
          insert into asset_row(row_id,stage_id,batch_id,line_no,source_key,validated_data,status,assigned_id,result_seq,checked_at)
          select 'fixed',stage_id,submission_id,2,'001-B2','{}','SUCCESS','001-B2',0,now() from asset_stage where submission_id=?
        """).param(second).update();
        jdbc.sql("update source_config set valid_until=now()").update();

        return first;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "001-A,설치,false,1",
        "001-B,설치,false,0",
        "001-A,철거,false,0",
        "001-A,설치,true,0"
    })
    @DisplayName("F-ITG-05 비콘 번호 변경은 같은 대여소의 단일 설치 정정에만 인정한다")
    void assetMappingCorrection(String stationId, String action, boolean ambiguous, int completed) {
        String first = seedCorrection("MAPPING");
        jdbc.sql("update asset_submission set status='HELD' where submission_id=?")
                .param(first)
                .update();
        jdbc.sql(
                        "update asset_row set validated_data=jsonb_build_object('stationId','001-A','action','설치') where row_id='r'")
                .update();
        jdbc.sql(
                        "update asset_row set validated_data=jsonb_build_object('stationId',?::text,'action',?::text) where row_id='fixed'")
                .params(stationId, action)
                .update();
        if (ambiguous) {
            jdbc.sql("update asset_stage set row_count=2,confirmed_rows=2 where submission_id=?")
                    .param(first)
                    .update();
            jdbc.sql("update asset_batch set row_count=2 where batch_id=?")
                    .param(first)
                    .update();
            jdbc.sql("""
              insert into asset_row(row_id,stage_id,batch_id,line_no,source_key,validated_data,status,reason_code,result_seq,checked_at)
              select 'other',stage_id,batch_id,3,'001-B3',validated_data,status,reason_code,result_seq,checked_at from asset_row where row_id='r'
            """).update();
        }
        var active = state("ACTIVE", 4, 4);
        org.mockito.Mockito.doReturn(json.createObjectNode().set("data", active))
                .when(tenant)
                .status("001");
        permission.apply(active);
        followups.execute();
        assertThat(count("tenant_followup where task='FILL_MISSING' and completed_at is not null"))
                .isEqualTo(completed);
    }
}
