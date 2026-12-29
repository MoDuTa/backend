package com.moduta.station.application.station;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.station.domain.station.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** F-STN-05·10 대여소와 비콘 일괄 등록. */
@Service
@RequiredArgsConstructor
public class ReceiveStationImport {
    static final int MAX_BATCHES = 5000;

    static boolean validBeacon(String id) {
        return id.matches("(?!000)[0-9]{3}-(?U)\\S{1,36}");
    }

    private final JdbcClient db;
    private final com.moduta.station.application.copy.ApplyTenantSnapshot snapshotCheck;
    private final TransactionTemplate tx;
    private final com.moduta.station.domain.copy.TenantSnapshotRepository tenant;

    private static BusinessException conflict() {
        return new BusinessException(STN_IMPORT_CONFLICT);
    }

    private static BusinessException unavailable() {
        return new BusinessException(STN_RESUME_UNAVAILABLE);
    }

    static void check(boolean value) {
        if (!value) throw new BusinessException(STN_INVALID_INPUT);
    }

    static void validate(String id, String stage) {
        check(StationIds.isRequestKey(id)
                && Set.of("STATION", "BEACON", "MAPPING").contains(stage));
    }

    static StationInfo info(JsonNode r) {
        check(r.path("latitude").isNumber()
                && r.path("longitude").isNumber()
                && r.path("rackCount").isIntegralNumber()
                && r.path("rackCount").canConvertToInt());
        for (String k : List.of("stationName", "address", "districtCode", "adminDongCode"))
            check(r.path(k).isString());
        for (String k : List.of("operatingHours", "closedDays"))
            check(!r.hasNonNull(k) || r.path(k).isString());
        return new StationInfo(
                r.path("stationName").asString(),
                r.path("address").asString(),
                r.path("latitude").decimalValue(),
                r.path("longitude").decimalValue(),
                r.path("districtCode").asString(),
                r.path("adminDongCode").asString(),
                r.path("rackCount").asInt(),
                r.path("operatingHours").asString(null),
                r.path("closedDays").asString(null));
    }

    public Map<String, Object> execute(String job, String key, JsonNode body, boolean resume) {
        String stage = body.path("stage").asString("");
        validate(job, stage);
        String field = resume ? "resumeSeq" : "batchNo";
        var number = body.path(field);
        long seq = number.asLong(0);
        check(number.isIntegralNumber()
                && number.canConvertToLong()
                && seq > 0
                && seq <= 9007199254740991L
                && key.equals(job + ":" + stage + (resume ? ":resume:" : ":batch:") + seq));
        var rows = body.path(resume ? "sourceKeys" : "rows");
        check(rows.isArray() && rows.size() > 0 && rows.size() <= 5000);
        Set<String> keys = new TreeSet<>();
        Set<Integer> lines = new HashSet<>();
        int count = body.path("batchCount").asInt(0);
        String submission = body.path("submissionId").asString("");
        if (!resume)
            check(body.path("batchCount").isIntegralNumber()
                    && body.path("batchCount").canConvertToInt()
                    && count <= MAX_BATCHES
                    && count >= seq
                    && StationIds.isRequestKey(submission));
        for (var r : rows) {
            var value = resume ? r : r.path("sourceKey");
            String source = value.asString("");
            check(value.isString()
                    && !source.isBlank()
                    && source.equals(source.strip())
                    && !source.contains("\0")
                    && source.getBytes(StandardCharsets.UTF_8).length <= 2048);
            if (!stage.equals("STATION")) check(validBeacon(source));
            if (!keys.add(source)) {
                check(!resume);
                throw conflict();
            }
            if (resume) continue;
            var line = r.path("rowNo");
            check(line.isIntegralNumber() && line.canConvertToInt() && line.asInt() >= 2);
            if (!lines.add(line.asInt())) throw conflict();
            Set<String> allowed = new HashSet<>(List.of("sourceKey", "rowNo"));
            if (stage.equals("STATION")) {
                allowed.addAll(List.of(
                        "stationName",
                        "address",
                        "latitude",
                        "longitude",
                        "districtCode",
                        "adminDongCode",
                        "rackCount",
                        "operatingHours",
                        "closedDays"));
                check(r.path("districtCode").asString("").matches("[0-9]{5}")
                        && r.path("adminDongCode").asString("").matches("[0-9]{10}"));
                for (var column : r)
                    if (column.isString()) check(!column.asString().contains("\0"));
                info(r);
            }
            if (stage.equals("MAPPING")) {
                allowed.addAll(List.of("stationId", "action"));
                String site = r.path("stationId").asString("");
                check(site.length() == 40
                        && StationIds.isLocal(site, site.substring(0, 3))
                        && Set.of("INSTALL", "REMOVE").contains(r.path("action").asString("")));
            }
            check(allowed.containsAll(r.propertyNames()));
        }
        String hash = db.sql("select encode(sha256(convert_to(cast(? as jsonb)::text,'UTF8')),'hex')")
                .param(body.toString())
                .query(String.class)
                .single();
        var previous = existing(job, stage, resume, seq, hash, keys);
        boolean accepted;
        if (previous.isPresent()) accepted = previous.get();
        else {

            accepted = Objects.requireNonNull(tx.execute(t -> {
                var locked = tenant.lockStatus();
                var actual = locked.snapshot().current();
                if (actual == null || !snapshotCheck.hasReconciledStatus(locked))
                    throw new BusinessException(STN_IMPORT_UNAVAILABLE);
                if (actual != null && actual.status().equals("ENDED"))
                    throw new BusinessException(STN_REGISTRATION_BLOCKED);
                db.sql("select pg_advisory_xact_lock(hashtext(?))")
                        .param(job)
                        .query((r, i) -> true)
                        .single();
                var replay = existing(job, stage, resume, seq, hash, keys);
                if (replay.isPresent()) return replay.get();
                if (resume) {
                    resume(job, seq, keys);
                    return true;
                }
                if (db.sql(
                                        "insert into import_job(job_id,submission_id,stage,batch_count,received_at) values(?,?,?,?,now()) on conflict do nothing")
                                .params(job, submission, stage, count)
                                .update()
                        == 1) {
                    db.sql(
                                    "insert into import_attempt(job_id,resume_seq,status,accepted_at) values(?,0,'RECEIVING',now())")
                            .param(job)
                            .update();
                } else if (!db.sql(
                                "select exists(select from import_job where job_id=? and stage=? and submission_id=? and batch_count=?)")
                        .params(job, stage, submission, count)
                        .query(Boolean.class)
                        .single()) throw conflict();
                db.sql("insert into import_batch(job_id,batch_no,body_hash,received_at) values(?,?,?,now())")
                        .params(job, (int) seq, hash)
                        .update();
                if (db.sql("""
insert into import_row(job_id,batch_no,row_no,source_key,target_station_id,action,source_fields)
select ?,?,(item->>'rowNo')::int,item->>'sourceKey',item->>'stationId',item->>'action',case when ?='STATION' then item end
from jsonb_array_elements(cast(? as jsonb)) item on conflict do nothing
""").params(job, (int) seq, stage, rows.toString()).update() != rows.size())
                    throw conflict();
                if (db.sql("select count(*) from import_batch where job_id=?")
                                .param(job)
                                .query(Integer.class)
                                .single()
                        == count) {
                    db.sql(
                                    "insert into import_result(job_id,resume_seq,row_no) select job_id,0,row_no from import_row where job_id=?")
                            .param(job)
                            .update();
                    db.sql("update import_attempt set status='READY' where job_id=? and resume_seq=0")
                            .param(job)
                            .update();
                }
                return true;
            }));
        }
        return Map.of("jobId", job, "stage", stage, field, seq, "accepted", accepted);
    }

    private Optional<Boolean> existing(
            String job, String stage, boolean resume, long seq, String hash, Set<String> keys) {
        var known = db.sql("select stage from import_job where job_id=?")
                .param(job)
                .query(String.class)
                .optional();
        if (known.isPresent() && !known.get().equals(stage)) throw conflict();
        if (!resume)
            return db.sql("select body_hash from import_batch where job_id=? and batch_no=?")
                    .params(job, seq)
                    .query(String.class)
                    .optional()
                    .map(v -> {
                        if (!v.equals(hash)) throw conflict();
                        return true;
                    });
        if (known.isEmpty()) throw unavailable();
        var old = db.sql(
                        "select source_key from import_result join import_row using(job_id,row_no) where job_id=? and resume_seq=?")
                .params(job, seq)
                .query(String.class)
                .list();
        if (!old.isEmpty()) {
            if (!new HashSet<>(old).equals(keys)) throw conflict();
            return Optional.of(true);
        }
        if (db.sql("select max(resume_seq) from import_attempt where job_id=?")
                        .param(job)
                        .query(Long.class)
                        .single()
                > seq) return Optional.of(false);
        return Optional.empty();
    }

    private void resume(String job, long seq, Set<String> keys) {
        if (!db.sql("select status from import_attempt where job_id=? order by resume_seq desc limit 1")
                .param(job)
                .query(String.class)
                .single()
                .equals("FINISHED")) throw unavailable();
        var pending = db.sql("""
 select r.source_key,coalesce(r.target_station_id,r.source_key) from import_row r join lateral
 (select status from import_result where job_id=r.job_id and row_no=r.row_no order by resume_seq desc limit 1) t on true
 where job_id=? and t.status='FAILED'
 """)
                .param(job)
                .query((r, i) -> Map.entry(r.getString(1), r.getString(2)))
                .list();
        var groups = new HashSet<String>();
        for (var row : pending) if (keys.contains(row.getKey())) groups.add(row.getValue());
        if (!keys.equals(pending.stream()
                .filter(r -> groups.contains(r.getValue()))
                .map(Map.Entry::getKey)
                .collect(java.util.stream.Collectors.toSet()))) throw unavailable();
        db.sql("insert into import_attempt(job_id,resume_seq,status,accepted_at) values(?,?,'READY',now())")
                .params(job, seq)
                .update();
        db.sql(
                        "insert into import_result(job_id,resume_seq,row_no) select job_id,:seq,row_no from import_row where job_id=:job and source_key in (:keys)")
                .param("job", job)
                .param("seq", seq)
                .param("keys", keys)
                .update();
    }
}
