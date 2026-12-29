package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.copy.TenantBikeRepository;
import com.moduta.common.core.error.BusinessException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** F-BIK-07 묶음 접수와 실패 행 재개를 작업별로 직렬화한다. */
@Service
@RequiredArgsConstructor
public class ReceiveBikeImport {
    private final JdbcClient db;
    private final TenantBikeRepository tenant;

    private record Input(int no, String source, String type, byte[] key) {}

    private record Job(String submission, int total, long last) {}

    private static void valid(boolean ok) {
        if (!ok) throw new BusinessException(BIK_INVALID_REQUEST);
    }

    private static void same(boolean ok) {
        if (!ok) throw new BusinessException(BIK_IMPORT_CONFLICT);
    }

    private static void resumable(boolean ok) {
        if (!ok) throw new BusinessException(BIK_RESUME_UNAVAILABLE);
    }

    private static void fields(JsonNode node, String... names) {
        valid(node.isObject() && node.size() == names.length);
        for (var name : names) valid(node.has(name));
    }

    private static long positive(JsonNode n) {
        valid(n.isIntegralNumber() && n.canConvertToLong() && n.asLong() > 0);
        return n.asLong();
    }

    private static int number(JsonNode n) {
        valid(n.canConvertToInt());
        return (int) positive(n);
    }

    private static String source(JsonNode node) {
        valid(node.isString());
        var value = node.asString().strip();
        valid(!value.isEmpty() && value.indexOf(0) < 0 && value.getBytes(StandardCharsets.UTF_8).length <= 2048);
        return value;
    }

    private static void size(JsonNode n) {
        valid(n.isArray() && n.size() > 0);
        if (n.size() > 5000) throw new BusinessException(BIK_BATCH_TOO_LARGE);
    }

    private static Input row(JsonNode node) {
        fields(node, "rowNo", "sourceKey", "bikeType", "devicePublicKey");
        int no = number(node.path("rowNo"));
        String type = node.path("bikeType").asString("");
        String key = node.path("devicePublicKey").asString("");
        valid(no >= 2 && Set.of("STANDARD", "ELECTRIC").contains(type) && key.length() == 44);
        try {
            var raw = Base64.getDecoder().decode(key);
            valid(raw.length == 32 && Base64.getEncoder().encodeToString(raw).equals(key));
            return new Input(no, source(node.path("sourceKey")), type, raw);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(BIK_INVALID_REQUEST);
        }
    }

    private static String hash(List<Input> rows) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var r : rows) {
                var bytes = r.source.getBytes(StandardCharsets.UTF_8);
                digest.update(
                        ByteBuffer.allocate(8).putInt(r.no).putInt(bytes.length).array());
                digest.update(bytes);
                digest.update(r.type.getBytes(StandardCharsets.UTF_8));
                digest.update(r.key);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void allowed() {
        if (tenant.blocked()) throw new BusinessException(BIK_IMPORT_BLOCKED);
    }

    private Optional<Job> lock(String job) {
        return db.sql(
                        "select source_submission_id,batch_count,last_resume_seq from bike_import_job where job_id=? for update")
                .param(job)
                .query((r, i) -> new Job(r.getString(1), r.getInt(2), r.getLong(3)))
                .optional();
    }

    @Transactional
    public Map<String, Object> execute(String job, String key, JsonNode body, boolean resume) {
        BikeNumber.requireRequestKey(job);
        valid(body.path("stage").isString());
        same("BIKE".equals(body.path("stage").asString()));
        tenant.lockForRegistration();
        if (resume) return resume(job, key, body);
        fields(body, "submissionId", "stage", "batchNo", "batchCount", "rows");
        int batch = number(body.path("batchNo")), total = number(body.path("batchCount"));
        String submission = body.path("submissionId").asString("");
        BikeNumber.requireRequestKey(submission);
        valid(batch <= total && key.equals(job + ":BIKE:batch:" + batch));
        size(body.path("rows"));
        var inputs = new ArrayList<Input>();
        var sources = new HashSet<String>();
        var numbers = new HashSet<Integer>();
        for (var node : body.path("rows")) {
            var input = row(node);
            same(sources.add(input.source) && numbers.add(input.no));
            inputs.add(input);
        }
        var signature = hash(inputs);
        var current = lock(job);
        if (current.isEmpty()) {
            allowed();
            db.sql(
                            "insert into bike_import_job(job_id,source_submission_id,batch_count) values(?,?,?) on conflict do nothing")
                    .params(job, submission, total)
                    .update();
            current = lock(job);
        }
        var state = current.orElseThrow();
        same(state.total == total && state.submission.equals(submission));
        var prior = db.sql("select content_hash=? and row_count=? from bike_import_batch where job_id=? and batch_no=?")
                .params(signature, inputs.size(), job, batch)
                .query(Boolean.class)
                .optional();
        if (prior.isPresent()) same(prior.get());
        else {
            allowed();
            db.sql("insert into bike_import_batch(job_id,batch_no,content_hash,row_count) values(?,?,?,?)")
                    .params(job, batch, signature, inputs.size())
                    .update();
            // 최대 5,000행을 한 번에 전송하고 하나라도 충돌하면 묶음 전체를 롤백한다.
            var values = String.join(",", Collections.nCopies(inputs.size(), "(?,?,?,?,?,?)"));
            var params = new ArrayList<Object>(inputs.size() * 6);
            for (var r : inputs) Collections.addAll(params, job, r.no, batch, r.source, r.type, r.key);
            same(db.sql(
                                    "insert into bike_import_row(job_id,row_no,batch_no,source_bike_ref,bike_type,source_public_key) values "
                                            + values + " on conflict do nothing")
                            .params(params)
                            .update()
                    == inputs.size());
            if (complete(job, total))
                db.sql(
                                "insert into bike_import_attempt(job_id,row_no,resume_seq) select job_id,row_no,0 from bike_import_row where job_id=?")
                        .param(job)
                        .update();
        }
        return Map.of("jobId", job, "stage", "BIKE", "batchNo", batch, "accepted", true);
    }

    private boolean complete(String job, int total) {
        return db.sql("select count(*) from bike_import_batch where job_id=?")
                        .param(job)
                        .query(Integer.class)
                        .single()
                == total;
    }

    private Map<String, Object> resume(String job, String key, JsonNode body) {
        fields(body, "stage", "resumeSeq", "sourceKeys");
        long seq = positive(body.path("resumeSeq"));
        valid(key.equals(job + ":BIKE:resume:" + seq));
        size(body.path("sourceKeys"));
        var keys = new HashSet<String>();
        for (var item : body.path("sourceKeys")) valid(keys.add(source(item)));
        var state = lock(job).orElseThrow(() -> new BusinessException(BIK_RESUME_UNAVAILABLE));
        boolean accepted = true;
        if (seq <= state.last) {
            var previous = db.sql(
                            "select source_bike_ref from bike_import_attempt join bike_import_row using(job_id,row_no) where job_id=? and resume_seq=?")
                    .params(job, seq)
                    .query(String.class)
                    .list();
            accepted = !previous.isEmpty();
            if (accepted) same(keys.equals(Set.copyOf(previous)));
        } else {
            allowed();
            resumable(complete(job, state.total));
            resumable(db.sql("""
                    insert into bike_import_attempt(job_id,row_no,resume_seq)
                    select job_id,row_no,:seq from bike_import_row r
                    where job_id=:job and source_bike_ref in (:refs) and bike_id is null
                    and (select attempt_status from bike_import_attempt a
                         where a.job_id=r.job_id and a.row_no=r.row_no
                         order by resume_seq desc limit 1) in ('FAILED','REJECTED')
                    """)
                            .param("seq", seq)
                            .param("job", job)
                            .param("refs", keys)
                            .update()
                    == keys.size());
            db.sql("update bike_import_job set last_resume_seq=?,updated_at=now() where job_id=?")
                    .params(seq, job)
                    .update();
        }
        return Map.of("jobId", job, "stage", "BIKE", "resumeSeq", seq, "accepted", accepted);
    }
}
