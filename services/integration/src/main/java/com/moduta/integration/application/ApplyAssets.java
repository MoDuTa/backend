package com.moduta.integration.application;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.integration.infra.*;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-ITG-04. 저장된 요청을 고정한 뒤 원본 서비스의 결과부터 조회한다. */
@Service
@RequiredArgsConstructor
public class ApplyAssets {
    private final JdbcClient db;
    private final TenantRecoveryAlerts alerts;
    private final TransactionTemplate tx;
    private final AssetPermission permission;
    private final com.moduta.integration.domain.AssetReconciliationRepository reconciliation;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    private final StationAssetGateway station;
    private final BikeAssetGateway bike;

    private record Work(
            String id,
            String job,
            String stage,
            String kind,
            int count,
            long seq,
            boolean readOnly,
            OffsetDateTime lease,
            long followupApplied) {}

    private record Input(String id, int line, String key, JsonNode values, String status, long seq, String issued) {}

    private static void require(boolean ok) {
        if (!ok) throw new IllegalStateException("원본 등록 결과 대조 보류");
    }

    public void execute(String id) {
        processClaim(id, 0);
    }

    void fillMissing(String id, long applied) {
        processClaim(id, applied);
    }

    private void processClaim(String id, long applied) {
        var claim = Objects.requireNonNull(tx.execute(t -> {
            if (applied > 0 && !reconciliation.lockEligible(permission.region(), id, applied))
                return Optional.<Work>empty();
            return claim(id, applied);
        }));
        if (claim.isEmpty()) return;
        var w = claim.get();
        try {
            process(w);
            if (!w.readOnly)
                db.sql(
                                "update asset_stage set timeout_count=0 where stage_id=? and timeout_count>0 and exists(select from asset_submission where submission_id=? and next_attempt_at=?)")
                        .params(w.stage, w.id, w.lease)
                        .update();
        } finally {
            db.sql(
                            "update asset_submission set next_attempt_at=clock_timestamp()+case when status='HELD' then interval '1 hour' else interval '30 seconds' end where submission_id=? and status in ('APPLYING','HELD') and next_attempt_at=?")
                    .params(id, w.lease)
                    .update();
        }
    }

    private JsonNode send(Work w, String operation, String key, JsonNode body) {
        return exchange(
                w,
                true,
                () -> w.kind.equals("BIKE")
                        ? bike.send(w.job, operation, key, body)
                        : station.send(w.job, operation, key, body));
    }

    // Tenant 판정 장애는 Station·Bike의 등록 무응답과 구분한다.
    private JsonNode exchange(Work w, boolean writing, java.util.function.Supplier<JsonNode> call) {
        try {
            return call.get();
        } catch (RemoteCallException ex) {
            if (!w.readOnly)
                tx.executeWithoutResult(t -> {
                    lock(w);
                    if (ex.isNoResponse()) {
                        retry(w);
                        return;
                    }
                    db.sql("update asset_stage set timeout_count=0 where stage_id=?")
                            .param(w.stage)
                            .update();
                    if (!writing || !Integer.valueOf(409).equals(ex.getStatus())) return;
                    String code = Objects.toString(ex.getCode(), "");
                    switch (code) {
                        case "STN_REGISTRATION_BLOCKED", "BIK_IMPORT_BLOCKED" -> {
                            recordIssue(w, "ITG_ASSET_PAUSED");
                            if (w.seq > 0) {
                                conflict(w);
                                return;
                            }
                            db.sql(
                                            "update asset_submission set status='HELD',next_attempt_at=clock_timestamp() where submission_id=?")
                                    .param(w.id)
                                    .update();
                        }
                        case "STN_IMPORT_CONFLICT",
                                "BIK_IMPORT_CONFLICT",
                                "STN_RESUME_UNAVAILABLE",
                                "BIK_RESUME_UNAVAILABLE" -> conflict(w);
                        default -> {
                            if (w.seq > 0) conflict(w);
                        }
                    }
                });
            throw ex;
        } catch (ResourceAccessException ex) {
            if (!w.readOnly)
                tx.executeWithoutResult(t -> {
                    lock(w);
                    retry(w);
                });
            throw ex;
        }
    }

    private void conflict(Work w) {
        boolean rejected = w.seq > 0
                && db.sql(
                                        "update asset_resume set rejected_at=clock_timestamp() where stage_id=? and resume_seq=? and requested_at is not null and accepted_at is null and rejected_at is null")
                                .params(w.stage, w.seq)
                                .update()
                        == 1;
        if (rejected) {
            db.sql(
                            "update asset_stage set last_seq=coalesce((select max(resume_seq) from asset_resume where stage_id=? and rejected_at is null and resume_seq<?),0) where stage_id=?")
                    .params(w.stage, w.seq, w.stage)
                    .update();
        } else {
            recordIssue(w, "ITG_JOB_CONTENT_CONFLICT");
        }
        db.sql(
                        "update asset_submission set status='HELD',next_attempt_at=case when ? then clock_timestamp() end where submission_id=?")
                .params(rejected, w.id)
                .update();
    }

    private void recordIssue(Work w, String error) {
        db.sql("""
insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,file_kind,action_status,required_evidence,is_correction,opened_at)
values(?,'SUBMISSION',?,'F-ITG-04',?,?,?,'NEEDED','SERVICE_RECORD',false,clock_timestamp()) on conflict do nothing
""")
                .params(numbers.nextUuid().toString(), w.id, w.stage, error, w.kind)
                .update();
    }

    private void retry(Work w) {
        if (db.sql("""
update asset_submission set next_attempt_at=clock_timestamp()+interval '1 hour'
where submission_id=? and exists(select from tenant_state where singleton_id=1 and status='ENDED')
""").param(w.id).update() == 1) return;
        int count = db.sql(
                        "update asset_stage set timeout_count=timeout_count+1 where stage_id=? returning timeout_count")
                .param(w.stage)
                .query(Integer.class)
                .single();
        boolean exhausted = count >= 11;
        int seconds = switch (count) {
            case 1 -> 1;
            case 2 -> 5;
            case 3 -> 30;
            default -> exhausted ? 3600 : 300;
        };
        db.sql(
                        "update asset_submission set status=case when ? then 'HELD' else 'APPLYING' end,next_attempt_at=clock_timestamp()+make_interval(secs=>?) where submission_id=?")
                .params(exhausted, seconds, w.id)
                .update();
        if (exhausted) alerts.asset(w.job, w.kind, false);
    }

    /** F-ITG-15 무응답 보류만 해제한다. 다음 실행에서 다시 조회한 뒤 여전히 미접수인 묶음만 보낸다. */
    private void requeueMissing(Work w, Set<Integer> missing) {
        if (!db.sql(
                        "select exists(select from asset_stage s join tenant_state t on t.singleton_id=1 where s.stage_id=? and s.timeout_count>=11 and t.status<>'ENDED')")
                .param(w.stage)
                .query(Boolean.class)
                .single()) return;
        long change = permission.refresh();
        tx.executeWithoutResult(t -> {
            lockPermission(w, change);
            lock(w);
            if (db.sql("""
select exists(select from asset_batch where stage_id=:stage and batch_no in (:missing) and accepted_at is not null)
or exists(select from asset_row where stage_id=:stage and status in ('SUCCESS','NOT_REGISTERED','FAILED'))
or exists(select from exception_case where target_kind='SUBMISSION' and target_ref=:id and error_class in ('ITG_JOB_CONTENT_CONFLICT','ITG_ASSET_PAUSED') and resolved_at is null)
""")
                    .param("stage", w.stage)
                    .param("id", w.id)
                    .param("missing", missing)
                    .query(Boolean.class)
                    .single()) return;
            if (db.sql(
                                    "update asset_stage set timeout_count=0,next_check_at=clock_timestamp() where stage_id=? and timeout_count>=11 and status not in ('FINISHED','SKIPPED')")
                            .param(w.stage)
                            .update()
                    == 1) {
                require(db.sql(
                                        "update asset_submission set status='APPLYING',next_attempt_at=clock_timestamp() where submission_id=? and status='HELD' and job_id=?")
                                .params(w.id, w.job)
                                .update()
                        == 1);
            }
        });
    }

    private void progress(Work w, JsonNode data) {
        var count = data.path("completedCount");
        require(count.isIntegralNumber() && count.canConvertToInt() && count.asInt() >= 0 && count.asInt() <= w.count);
        tx.executeWithoutResult(t -> {
            lock(w);
            boolean stalled = db.sql("""
update asset_stage set progress_at=case when progress_at is null or confirmed_rows<? then clock_timestamp() else progress_at end,
confirmed_rows=greatest(confirmed_rows,?),last_checked_at=clock_timestamp()
where stage_id=? returning progress_at<=clock_timestamp()-interval '1 hour'
""")
                    .params(count.asInt(), count.asInt(), w.stage)
                    .query(Boolean.class)
                    .single();
            if (stalled) alerts.asset(w.job, w.kind, true);
        });
    }

    private Optional<Work> claim(String id, long applied) {
        var lease = db.sql("""
 update asset_submission set status=case when status='HELD' then 'HELD' else 'APPLYING' end,job_id=coalesce(job_id,?),next_attempt_at=clock_timestamp()+interval '5 minutes'
 where submission_id=? and (status in ('READY','APPLYING') or (status='HELD' and next_attempt_at is not null)) and (next_attempt_at is null or next_attempt_at<=now()) returning next_attempt_at
 """)
                .params(numbers.nextUuid().toString(), id)
                .query(OffsetDateTime.class)
                .optional();
        if (lease.isEmpty()) return Optional.empty();
        var work = db.sql("""
 select job_id,stage_id,s.kind,s.row_count,coalesce(last_seq,0),a.status='HELD' from asset_submission a join asset_stage s using(submission_id)
 where submission_id=? and s.status not in ('SKIPPED','FINISHED') order by (s.kind='BIKE'),s.kind limit 1
 """)
                .param(id)
                .query((r, i) -> new Work(
                        id,
                        r.getString(1),
                        r.getString(2),
                        r.getString(3),
                        r.getInt(4),
                        r.getLong(5),
                        r.getBoolean(6),
                        lease.get(),
                        applied))
                .single();
        require(work.count > 0);
        return Optional.of(work);
    }

    private void lockPermission(Work w, long change) {
        permission.lock(change);
        if (w.followupApplied > 0 && !reconciliation.lockEligible(permission.region(), w.id, w.followupApplied))
            throw new IllegalStateException("활성 전환 자산 보충 조건 변경");
    }

    private void lock(Work w) {
        require(db.sql(
                        "select submission_id from asset_submission where submission_id=? and next_attempt_at=? and status in ('APPLYING','HELD') for update")
                .params(w.id, w.lease)
                .query(String.class)
                .optional()
                .isPresent());
    }

    private List<Input> inputs(Work w) {
        var rows = db.sql("""
 select row_id,line_no,source_key,validated_data::text,status,coalesce(result_seq,0),coalesce(assigned_id,'') from asset_row where stage_id=? order by line_no
 """)
                .param(w.stage)
                .query((r, i) -> new Input(
                        r.getString(1),
                        r.getInt(2),
                        r.getString(3),
                        json.readTree(r.getString(4)),
                        r.getString(5),
                        r.getLong(6),
                        r.getString(7)))
                .list();
        require(rows.size() == w.count);
        return rows;
    }

    private JsonNode batch(Work w, List<Input> inputs, int n, int total) {
        var body = json.createObjectNode()
                .put("submissionId", w.id)
                .put("stage", w.kind)
                .put("batchNo", n)
                .put("batchCount", total);
        var rows = body.putArray("rows");
        for (var row : inputs) {
            var fields = row.values;
            var out = rows.addObject().put("rowNo", row.line).put("sourceKey", row.key);
            switch (w.kind) {
                case "STATION" -> {
                    for (var key : List.of(
                            "stationName", "address", "districtCode", "adminDongCode", "operatingHours", "closedDays"))
                        if (!fields.path(key).asString("").isBlank())
                            out.put(key, fields.path(key).asString());
                    for (var key : List.of("latitude", "longitude"))
                        out.put(key, new java.math.BigDecimal(fields.path(key).asString()));
                    out.put(
                            "rackCount",
                            Integer.parseInt(fields.path("rackCount").asString()));
                }
                case "MAPPING" ->
                    out.put("stationId", fields.path("stationId").asString())
                            .put(
                                    "action",
                                    switch (fields.path("action").asString()) {
                                        case "설치" -> "INSTALL";
                                        case "철거" -> "REMOVE";
                                        default -> throw new IllegalStateException("매핑 확인");
                                    });
                case "BIKE" ->
                    out.put("devicePublicKey", fields.path("devicePublicKey").asString())
                            .put(
                                    "bikeType",
                                    switch (fields.path("bikeType").asString()) {
                                        case "일반형" -> "STANDARD";
                                        case "전기형" -> "ELECTRIC";
                                        default -> throw new IllegalStateException("종류 확인");
                                    });
                case "BEACON" -> {}
                default -> throw new IllegalStateException("단계 확인");
            }
        }
        return body;
    }

    private JsonNode read(Work w, @Nullable String cursor) {
        var page = exchange(
                w,
                false,
                () -> w.kind.equals("BIKE")
                        ? bike.results(w.job, w.kind, cursor)
                        : station.results(w.job, w.kind, cursor));
        var data = page.path("data");
        if (!w.job.equals(data.path("jobId").asString(""))
                || !w.kind.equals(data.path("stage").asString(""))) {
            if (ended() && data.hasNonNull("jobId") && data.hasNonNull("stage")) throw new EvidenceConflict();
            throw new IllegalStateException();
        }
        if (ended()) {
            var seq = data.path("lastResumeSeq");
            if (seq.isIntegralNumber() && (!seq.canConvertToLong() || seq.asLong() > w.seq))
                throw sequenceConflict(w, seq);
            for (var result : data.path("rows")) {
                var rowSeq = result.path("resumeSeq");
                if (rowSeq.isIntegralNumber() && (!rowSeq.canConvertToLong() || rowSeq.asLong() > w.seq))
                    throw sequenceConflict(w, rowSeq);
            }
        }
        return page;
    }

    private boolean ended() {
        return db.sql("select exists(select from tenant_state where singleton_id=1 and status='ENDED')")
                .query(Boolean.class)
                .single();
    }

    private static EvidenceConflict sequenceConflict(Work w, JsonNode seq) {
        org.slf4j.LoggerFactory.getLogger(ApplyAssets.class)
                .warn("자산 결과 순번 초과 stage={} sent={} received={}", w.stage, w.seq, seq);
        return new EvidenceConflict();
    }

    private static Input checkedRow(List<Input> rows, int index, JsonNode result, boolean closing) {
        var number = result.path("rowNo");
        var key = result.path("sourceKey");
        require(number.isIntegralNumber() && number.canConvertToInt() && key.isString());
        int line = number.asInt();
        if (index < rows.size()) {
            var expected = rows.get(index);
            if (expected.line == line && expected.key.equals(key.asString())) return expected;
            // 뒤에 올 정상 행만 먼저 보이면 중간 행 누락으로 보고 재조회한다.
            if (line > expected.line
                    && rows.subList(index + 1, rows.size()).stream()
                            .anyMatch(r -> r.line == line && r.key.equals(key.asString())))
                throw new IllegalStateException();
        }
        if (closing) throw new EvidenceConflict(index < rows.size() ? rows.get(index).line : 0);
        throw new IllegalStateException();
    }

    private static void checkSuccess(Work w, Input row, JsonNode result) {
        if (!row.status.equals("SUCCESS")) return;
        String field = switch (w.kind) {
            case "BIKE" -> "bikeNo";
            case "STATION" -> "stationId";
            default -> "";
        };
        if (result.path("notRegistered").asBoolean(false)
                || !"SUCCEEDED".equals(result.path("status").asString(""))
                || (!field.isEmpty() && !row.issued.equals(result.path(field).asString(""))))
            throw new EvidenceConflict(row.line);
    }

    private static final class EvidenceConflict extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        final int line;

        EvidenceConflict() {
            this(0);
        }

        EvidenceConflict(int line) {
            this.line = line;
        }
    }

    private void reviewConflict(Work w, int line) {
        tx.executeWithoutResult(t -> {
            lock(w);
            require(ended());
            db.sql("""
insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,file_kind,line_no,action_status,required_evidence,is_correction,opened_at)
values(?,'SUBMISSION',?,'F-ITG-14',?,'ITG_ASSET_RESULT_CONFLICT',?,nullif(?,0),'NEEDED','SERVICE_RECORD',false,clock_timestamp())
on conflict do nothing
""")
                    .params(numbers.nextUuid().toString(), w.id, w.stage, w.kind, line)
                    .update();
            db.sql("update asset_submission set status='HELD',next_attempt_at=null where submission_id=?")
                    .param(w.id)
                    .update();
        });
    }

    private void process(Work w) {
        if (!ended()) {
            processResult(w);
            return;
        }
        try {
            boolean pending =
                    db.sql("""
select exists(select from asset_row r join asset_batch b using(stage_id,batch_id) where r.stage_id=? and b.sent_at is not null and r.status in ('PENDING','UNKNOWN'))
or exists(select from asset_resume x join asset_resume_row d using(stage_id,resume_id) where x.stage_id=? and x.requested_at is not null and x.rejected_at is null and d.confirmed_at is null)
""").params(w.stage, w.stage).query(Boolean.class).single();
            if (!pending) {
                tx.executeWithoutResult(t -> {
                    lock(w);
                    if (!db.sql("select exists(select from asset_batch where stage_id=? and sent_at is not null)")
                            .param(w.stage)
                            .query(Boolean.class)
                            .single()) {
                        db.sql("update asset_submission set status='HELD',next_attempt_at=null where submission_id=?")
                                .param(w.id)
                                .update();
                        return;
                    }
                    db.sql("update asset_stage set status='FINISHED',next_check_at=null where stage_id=?")
                            .param(w.stage)
                            .update();
                    finishEnded(w);
                });
                return;
            }
            processResult(w);
        } catch (EvidenceConflict conflict) {
            reviewConflict(w, conflict.line);
            throw conflict;
        } finally {
            db.sql(
                            "update asset_submission set next_attempt_at=clock_timestamp()+interval '1 hour' where submission_id=? and next_attempt_at=?")
                    .params(w.id, w.lease)
                    .update();
        }
    }

    private void finishEnded(Work w) {
        db.sql("""
update asset_submission a set status=case when exists(select from asset_stage s where s.submission_id=a.submission_id and s.status not in ('SKIPPED','FINISHED')) then 'APPLYING' else 'HELD' end,next_attempt_at=null where submission_id=?
""").param(w.id).update();
    }

    private void processResult(Work w) {
        var rows = inputs(w);
        var page = read(w, null);
        var data = page.path("data");
        String status = data.path("status").asString("");
        if (Set.of("BLOCKED", "NOT_RECEIVED").contains(status)
                && data.path("stageNotRegistered").isBoolean()
                && data.path("stageNotRegistered").asBoolean()
                && data.path("rows").isArray()
                && data.path("rows").size() == 0) {
            var writes = data.path("inFlightWrites");
            var completed = data.path("completedCount");
            var seq = data.path("lastResumeSeq");
            require(data.path("writesBlocked").isBoolean()
                    && data.path("writesBlocked").asBoolean()
                    && writes.isIntegralNumber()
                    && writes.canConvertToInt()
                    && writes.asInt() == 0
                    && completed.isIntegralNumber()
                    && completed.canConvertToInt()
                    && completed.asInt() == 0
                    && (!data.hasNonNull("lastResumeSeq")
                            || (seq.isIntegralNumber()
                                    && seq.canConvertToLong()
                                    && seq.asLong() >= 0
                                    && seq.asLong() <= w.seq))
                    && page.path("page").path("nextCursor").isNull());
            tx.executeWithoutResult(t -> confirmUnregistered(w));
            return;
        }
        if (ended()) {
            require(!status.equals("NOT_RECEIVED"));
            if (status.equals("RECEIVING") || status.equals("PROCESSING")) return;
            if (data.path("lastResumeSeq").asLong(-1) < w.seq) {
                confirmLostResume(w, rows, page);
                return;
            }
        }
        if (status.equals("NOT_RECEIVED") || status.equals("RECEIVING")) {
            if (!data.path("writesBlocked").isBoolean()
                    || data.path("writesBlocked").asBoolean()
                    || w.seq != 0) return;
            int total = (w.count + 4999) / 5000;
            Set<Integer> missing = new TreeSet<>();
            if (status.equals("NOT_RECEIVED")) for (int n = 1; n <= total; n++) missing.add(n);
            else
                for (var value : data.path("missingBatchNos")) {
                    require(value.isIntegralNumber() && value.canConvertToInt());
                    int n = value.asInt(-1);
                    require(n > 0 && n <= total && missing.add(n));
                }
            require(!missing.isEmpty());
            if (w.readOnly) {
                requeueMissing(w, missing);
                return;
            }
            long change = permission.refresh();
            for (int n : missing) {
                var chunk = rows.subList((n - 1) * 5000, Math.min(n * 5000, w.count));
                var body = batch(w, chunk, n, total);
                String hash = ReceiveAssets.digest(json.writeValueAsBytes(body));
                boolean prepared = Boolean.TRUE.equals(tx.execute(t -> {
                    lockPermission(w, change);
                    lock(w);
                    var batchId = db.sql("""
 insert into asset_batch(batch_id,stage_id,batch_no,row_count,payload_hash,sent_at) values(?,?,?,?,?,clock_timestamp())
 on conflict(stage_id,batch_no) do update set sent_at=asset_batch.sent_at where asset_batch.payload_hash=excluded.payload_hash and asset_batch.accepted_at is null returning batch_id
 """)
                            .params(numbers.nextUuid().toString(), w.stage, n, chunk.size(), hash)
                            .query(String.class)
                            .optional();
                    if (batchId.isEmpty()) {
                        conflict(w);
                        return false;
                    }
                    require(db.sql(
                                            "update asset_row set batch_id=?,status='PENDING' where stage_id=? and line_no between ? and ? and status in ('VALID','PENDING')")
                                    .params(batchId.get(), w.stage, chunk.getFirst().line, chunk.getLast().line)
                                    .update()
                            == chunk.size());
                    db.sql(
                                    "update asset_stage set status='SENDING',batch_count=?,next_check_at=clock_timestamp()+interval '30 seconds' where stage_id=?")
                            .params(total, w.stage)
                            .update();
                    return true;
                }));
                if (!prepared) return;
                String key = w.job + ":" + w.kind + ":batch:" + n;
                var ack = send(w, "batches", key, body).path("data");
                require(w.job.equals(ack.path("jobId").asString(""))
                        && w.kind.equals(ack.path("stage").asString(""))
                        && ack.path("batchNo").asInt(-1) == n
                        && ack.path("accepted").asBoolean(false));
                db.sql(
                                "update asset_batch set accepted_at=coalesce(accepted_at,clock_timestamp()) where stage_id=? and batch_no=?")
                        .params(w.stage, n)
                        .update();
            }
            return;
        }
        long seq = data.path("lastResumeSeq").asLong(-1);
        if (seq < w.seq) {
            if (w.seq <= 0
                    || !status.equals("COMPLETED")
                    || !data.path("lastResumeSeq").isIntegralNumber()
                    || !data.path("lastResumeSeq").canConvertToLong()
                    || seq < 0
                    || !data.path("writesBlocked").isBoolean()
                    || data.path("writesBlocked").asBoolean()) return;
            if (w.readOnly) {
                requeueResume(w);
            } else if (resumePending(w, false)) resume(w, rows);
            return;
        }
        require(seq == w.seq);
        if (status.equals("PROCESSING")) {
            progress(w, data);
            return;
        }
        require(status.equals("COMPLETED") || status.equals("BLOCKED"));
        boolean blocked = status.equals("BLOCKED");
        if (blocked)
            require(data.path("writesBlocked").asBoolean(false)
                    && data.path("inFlightWrites").asInt(-1) == 0);
        boolean closing = ended();
        var results = new ArrayList<JsonNode>();
        Set<String> seen = new HashSet<>();
        while (true) {
            data = page.path("data");
            require(data.path("lastResumeSeq").asLong(-1) == seq
                    && status.equals(data.path("status").asString(""))
                    && data.path("rows").isArray()
                    && data.path("rows").size() <= 5000);
            for (var result : data.path("rows")) {
                var original = checkedRow(rows, results.size(), result, closing);
                long value = result.path("resumeSeq").asLong(-1);
                if (closing) checkSuccess(w, original, result);
                require(value >= original.seq && value <= seq);
                results.add(result);
            }
            require(page.path("page").has("nextCursor"));
            String cursor = page.path("page").path("nextCursor").asString("");
            if (cursor.isEmpty()) break;
            require(seen.add(cursor)
                    && results.size() < rows.size()
                    && data.path("rows").size() > 0);
            page = read(w, cursor);
        }
        require(results.size() == rows.size() && data.path("completedCount").asLong(-1) == rows.size());
        tx.executeWithoutResult(t -> {
            lock(w);
            for (int i = 0; i < rows.size(); i++) save(w, rows.get(i), results.get(i), blocked);
            db.sql("update asset_batch set accepted_at=coalesce(accepted_at,clock_timestamp()) where stage_id=?")
                    .param(w.stage)
                    .update();
            db.sql(
                            "update asset_stage set status='FINISHED',timeout_count=0,last_seq=?,confirmed_rows=row_count,next_check_at=null,last_checked_at=clock_timestamp() where stage_id=?")
                    .params(seq, w.stage)
                    .update();
            db.sql("""
 update asset_submission a set status=case when exists(select from asset_stage s where s.submission_id=a.submission_id and s.status not in ('SKIPPED','FINISHED')) then 'APPLYING'
 when exists(select from asset_stage s join asset_row using(stage_id) where s.submission_id=a.submission_id and asset_row.status<>'SUCCESS') then 'HELD' else 'COMPLETE' end,next_attempt_at=null where submission_id=?
 """).param(w.id).update();
        });
    }

    private void save(Work w, Input row, JsonNode result, boolean blocked) {
        String status = result.path("status").asString("");
        long seq = result.path("resumeSeq").asLong(-1);
        String reason = result.path("failureReason").asString("");
        String beacon = result.path("beaconStatus").asString("");
        boolean isAsset = Set.of("BIKE", "STATION").contains(w.kind);
        String assigned = isAsset
                ? result.path(w.kind.equals("BIKE") ? "bikeNo" : "stationId").asString("")
                : row.key;
        if (w.kind.equals("BIKE") && status.equals("REJECTED")) status = "FAILED";
        boolean success = status.equals("SUCCEEDED");
        require(success
                || status.equals("FAILED")
                || (blocked
                        && status.equals("NOT_REGISTERED")
                        && result.path("notRegistered").asBoolean(false)));
        if (row.status.equals("SUCCESS")) {
            if (ended() && (!success || !assigned.equals(row.issued))) throw new EvidenceConflict(row.line);
            require(success && assigned.equals(row.issued) && seq == row.seq);
            return;
        }
        if (w.seq > 0) {
            boolean selected = db.sql(
                            "select exists(select from asset_resume join asset_resume_row using(resume_id,stage_id) where stage_id=? and resume_seq=? and row_id=?)")
                    .params(w.stage, w.seq, row.id)
                    .query(Boolean.class)
                    .single();
            require(seq == (selected ? w.seq : row.seq));
            if (selected)
                db.sql(
                                "update asset_resume_row set result_code=?,confirmed_at=clock_timestamp() where row_id=? and resume_id=(select resume_id from asset_resume where stage_id=? and resume_seq=?)")
                        .params(success ? "SUCCESS" : status, row.id, w.stage, w.seq)
                        .update();
        }
        if (success) {
            require(reason.isBlank());
            if (isAsset) {
                require(assigned.matches(permission.region()
                        + (w.kind.equals("BIKE")
                                ? "-(?!000000)[0-9]{6}"
                                : "-[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")));
                db.sql("""
 insert into asset_identity(identity_id,row_id,source_system_id,asset_kind,legacy_asset_id,moduta_asset_id,valid_from,mapping_version,evidence_ref)
 select ?,?,c.source_system_id,?,?,?,a.accepted_at,c.mapping_version,a.submission_id from asset_submission a join source_config c using(config_id) where submission_id=?
 """)
                        .params(numbers.nextUuid().toString(), row.id, w.kind, row.key, assigned, w.id)
                        .update();
            } else require(Set.of("INSTALLED", "UNINSTALLED", "REMOVED").contains(beacon));
            db.sql(
                            "update exception_case set action_status='RESOLVED',required_evidence=null,resolved_at=clock_timestamp() where target_kind='ROW' and target_ref=? and stage_code='F-ITG-04' and resolved_at is null")
                    .param(row.id)
                    .update();
        } else {
            require(!reason.isBlank() && reason.length() <= 40);
            db.sql("""
 insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,file_kind,action_status,required_evidence,line_no,is_correction,opened_at)
 values(?,'ROW',?,'F-ITG-04',?,?,?,'NEEDED',?,?,false,clock_timestamp()) on conflict do nothing
 """)
                    .params(
                            numbers.nextUuid().toString(),
                            row.id,
                            reason,
                            switch (reason) {
                                case "STN_WRITE_BLOCKED", "BIK_WRITE_BLOCKED" -> "ITG_ASSET_PAUSED";
                                case "BIK_ROW_KEY_REVOKED" -> "ITG_DEVICE_KEY_REVOKED";
                                case "BIK_PUBLIC_KEY_CONFLICT", "BIK_ROW_KEY_CONFLICT" -> "ITG_DEVICE_KEY_CONFLICT";
                                default -> w.kind.equals("BIKE") ? "ITG_ASSET_STALLED" : "ITG_STATION_ROW_FAILED";
                            },
                            w.kind,
                            reason.equals("BIK_ROW_KEY_REVOKED") ? "SOURCE_VERSION" : "SERVICE_RECORD",
                            row.line)
                    .update();
        }
        db.sql("""
 update asset_row set status=?,assigned_id=?,beacon_status=?,result_seq=?,reason_code=?,checked_at=clock_timestamp(),final_proof=? where row_id=?
 """)
                .param(success ? "SUCCESS" : status)
                .param(success ? assigned : null)
                .param(success && !isAsset ? beacon : null)
                .param(seq)
                .param(success ? null : reason)
                .param(blocked ? w.job : null)
                .param(row.id)
                .update();
    }

    /** R-ITG-03 응답을 받지 못한 재개만 다시 선점한다. 전송 직전에 원본과 지역 상태를 재조회한다. */
    private void requeueResume(Work w) {
        if (!resumePending(w, true)) return;
        long change = permission.refresh();
        tx.executeWithoutResult(t -> {
            lockPermission(w, change);
            lock(w);
            if (!resumePending(w, true)) return;
            require(db.sql(
                                    "update asset_submission set status='APPLYING', next_attempt_at=clock_timestamp() where submission_id=? and status='HELD' and job_id=?")
                            .params(w.id, w.job)
                            .update()
                    == 1);
            db.sql("update asset_stage set timeout_count=0,next_check_at=clock_timestamp() where stage_id=?")
                    .param(w.stage)
                    .update();
        });
    }

    private boolean resumePending(Work w, boolean recovery) {
        return db.sql("""
select exists(select from asset_resume x join asset_stage s using(stage_id)
 where s.stage_id=? and x.resume_seq=? and s.last_seq=x.resume_seq
 and x.rejected_at is null and x.accepted_at is null
 and (not ? or s.timeout_count>=11)
 and exists(select from asset_resume_row r where r.resume_id=x.resume_id)
 and not exists(select from asset_resume_row r where r.resume_id=x.resume_id and r.confirmed_at is not null)
 and not exists(select from exception_case where target_kind='SUBMISSION' and target_ref=?
 and occurrence_key=s.stage_id and error_class in ('ITG_JOB_CONTENT_CONFLICT','ITG_ASSET_PAUSED') and resolved_at is null))
""")
                .params(w.stage, w.seq, recovery, w.id)
                .query(Boolean.class)
                .single();
    }

    private void resume(Work w, List<Input> rows) {
        require(w.seq > 0);
        List<String> keys =
                db.sql("""
 select source_key from asset_resume join asset_resume_row using(stage_id,resume_id) join asset_row using(stage_id,row_id)
 where stage_id=? and resume_seq=? and rejected_at is null order by line_no
 """).params(w.stage, w.seq).query(String.class).list();
        require(!keys.isEmpty() && keys.size() <= rows.size());
        var body = json.createObjectNode().put("stage", w.kind).put("resumeSeq", w.seq);
        body.set("sourceKeys", json.valueToTree(keys));
        long change = permission.refresh();
        tx.executeWithoutResult(t -> {
            lockPermission(w, change);
            lock(w);
            require(resumePending(w, false));
            db.sql(
                            "update asset_resume set requested_at=coalesce(requested_at,clock_timestamp()) where stage_id=? and resume_seq=?")
                    .params(w.stage, w.seq)
                    .update();
        });
        String key = w.job + ":" + w.kind + ":resume:" + w.seq;
        var reply = send(w, "resumptions", key, body).path("data");
        require(reply.path("accepted").asBoolean(false)
                && reply.path("resumeSeq").asLong(-1) == w.seq
                && reply.path("jobId").asString("").equals(w.job)
                && reply.path("stage").asString("").equals(w.kind));
        db.sql(
                        "update asset_resume set accepted_at=coalesce(accepted_at,clock_timestamp()) where stage_id=? and resume_seq=?")
                .params(w.stage, w.seq)
                .update();
    }

    /** F-ITG-14 이전 순번의 실패만으로는 유실된 재개 요청의 결과를 확정하지 않는다. */
    private void confirmLostResume(Work w, List<Input> rows, JsonNode first) {
        if (w.seq <= 0) return;
        var page = first;
        var seen = new HashSet<String>();
        var evidence = new HashSet<String>();
        int index = 0;
        while (true) {
            var data = page.path("data");
            var writes = data.path("inFlightWrites");
            require(data.path("writesBlocked").isBoolean()
                    && data.path("writesBlocked").asBoolean()
                    && writes.isIntegralNumber()
                    && writes.canConvertToInt()
                    && writes.asInt() == 0
                    && Set.of("BLOCKED", "COMPLETED")
                            .contains(data.path("status").asString(""))
                    && data.path("lastResumeSeq").equals(first.path("data").path("lastResumeSeq"))
                    && data.path("rows").isArray()
                    && data.path("rows").size() <= 5000);
            for (var result : data.path("rows")) {
                var row = checkedRow(rows, index++, result, true);
                checkSuccess(w, row, result);
                if (result.path("notRegistered").isBoolean()
                        && result.path("notRegistered").asBoolean()) {

                    require(!row.status.equals("SUCCESS")
                            && Set.of("FAILED", "REJECTED", "NOT_REGISTERED")
                                    .contains(result.path("status").asString("")));
                    evidence.add(row.id);
                }
            }
            var next = page.path("page").path("nextCursor");
            if (next.isNull()) break;
            require(next.isString() && !next.asString().isBlank() && seen.add(next.asString()) && index < rows.size());
            page = read(w, next.asString());
        }
        require(index == rows.size());
        tx.executeWithoutResult(t -> {
            lock(w);
            require(ended());
            for (var row : rows) {
                if (!evidence.contains(row.id)) continue;
                int marked = db.sql("""
update asset_resume_row d set result_code='NOT_REGISTERED',confirmed_at=clock_timestamp()
from asset_resume x where x.stage_id=d.stage_id and x.resume_id=d.resume_id and x.stage_id=? and x.resume_seq=? and d.row_id=?
and x.requested_at is not null and x.rejected_at is null and d.confirmed_at is null
""").params(w.stage, w.seq, row.id).update();
                if (marked == 1) {
                    String reason = w.kind.equals("BIKE") ? "BIK_WRITE_BLOCKED" : "STN_WRITE_BLOCKED";
                    require(db.sql(
                                            "update asset_row set status='NOT_REGISTERED',reason_code=?,result_seq=?,checked_at=clock_timestamp(),final_proof=? where stage_id=? and row_id=? and status<>'SUCCESS'")
                                    .params(reason, w.seq, w.job, w.stage, row.id)
                                    .update()
                            == 1);
                    db.sql("""
insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,file_kind,action_status,required_evidence,line_no,is_correction,opened_at)
values(?,'ROW',?,'F-ITG-04',?,'ITG_ASSET_PAUSED',?,'NEEDED','SERVICE_RECORD',?,false,clock_timestamp()) on conflict do nothing
""")
                            .params(numbers.nextUuid().toString(), row.id, reason, w.kind, row.line)
                            .update();
                }
            }
            if (db.sql("""
update asset_stage s set status='FINISHED',next_check_at=null,last_checked_at=clock_timestamp(),
confirmed_rows=(select count(*) from asset_row a where a.stage_id=s.stage_id and a.status in ('SUCCESS','FAILED','NOT_REGISTERED'))
where stage_id=? and not exists(select from asset_resume x join asset_resume_row d using(stage_id,resume_id)
where x.stage_id=? and x.requested_at is not null and x.rejected_at is null and d.confirmed_at is null)
""").params(w.stage, w.stage).update() == 1) finishEnded(w);
        });
    }

    /** F-ITG-14 원본에서 단계 전체 미등록을 확인한 경우에도 전송 이력이 있는 행만 확정한다. */
    private void confirmUnregistered(Work w) {
        require(db.sql("select status='ENDED' from tenant_state where singleton_id=1 for share")
                .query(Boolean.class)
                .optional()
                .orElse(false));
        lock(w);
        if (db.sql("select exists(select from asset_row where stage_id=? and status='SUCCESS')")
                .param(w.stage)
                .query(Boolean.class)
                .single()) throw new EvidenceConflict();
        String reason = w.kind.equals("BIKE") ? "BIK_WRITE_BLOCKED" : "STN_WRITE_BLOCKED";
        db.sql("""
with marked as (update asset_row r set status='NOT_REGISTERED',reason_code=?,final_proof=?,checked_at=clock_timestamp(),result_seq=?
from asset_batch b where b.stage_id=? and b.stage_id=r.stage_id and b.batch_id=r.batch_id and b.sent_at is not null
and r.status in ('PENDING','UNKNOWN')
returning r.row_id,r.line_no)
select row_id,line_no from marked
""")
                .params(reason, w.job, w.seq, w.stage)
                .query((r, i) -> Map.entry(r.getString(1), r.getInt(2)))
                .list()
                .forEach(row -> db.sql("""
insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,file_kind,action_status,required_evidence,line_no,is_correction,opened_at)
values(?,'ROW',?,'F-ITG-04',?,'ITG_ASSET_PAUSED',?,'NEEDED','SERVICE_RECORD',?,false,clock_timestamp()) on conflict do nothing
""")
                        .params(numbers.nextUuid().toString(), row.getKey(), reason, w.kind, row.getValue())
                        .update());
        db.sql("""
update asset_stage set status='FINISHED',next_check_at=null,last_checked_at=clock_timestamp(),
confirmed_rows=(select count(*) from asset_row where stage_id=? and status in ('SUCCESS','FAILED','NOT_REGISTERED'))
where stage_id=?
""").params(w.stage, w.stage).update();
        db.sql("""
update asset_submission a set status=case when exists(
 select from asset_stage s join asset_row r using(stage_id) join asset_batch b using(stage_id,batch_id)
 where s.submission_id=a.submission_id and s.status<>'FINISHED' and b.sent_at is not null and r.status in ('PENDING','UNKNOWN'))
 then 'APPLYING' else 'HELD' end,next_attempt_at=null where submission_id=?
""").param(w.id).update();
    }
}
