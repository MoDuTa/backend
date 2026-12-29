package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class ValidateAssets {
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final BusinessNumbers numbers;
    private final AssetPermission permission;
    private final JsonMapper json;

    public interface Source {
        byte[] read(String reference, long length) throws IOException;
    }

    private record Stage(String id, String kind, String ref, long length, String hash, int rows) {}
    /** 복구 시각을 소유권 확인에도 사용한다. 이전 실행이 늦게 돌아와도 새 결과를 덮지 않는다. */
    public void execute(String id, Source source, Set<String> areas) throws IOException {
        var lease = db.sql("""
 update asset_submission set status='VALIDATING',next_attempt_at=clock_timestamp()+interval '5 minutes'
 where submission_id=? and (status='RECEIVED' or (status='VALIDATING' and next_attempt_at<=now()))
 returning next_attempt_at
 """).param(id).query(OffsetDateTime.class).optional();
        if (lease.isEmpty()) return;
        var stages = db.sql(
                        "select stage_id,kind,file_ref,file_bytes,file_hash,row_count from asset_stage where submission_id=? order by kind")
                .param(id)
                .query((r, i) -> new Stage(
                        r.getString(1), r.getString(2), r.getString(3), r.getLong(4), r.getString(5), r.getInt(6)))
                .list();
        if (stages.isEmpty()) throw new IllegalStateException("제출 파일 누락");
        Map<String, AssetCsv.Report> reports = new LinkedHashMap<>();
        try {
            for (var s : stages) {
                byte[] bytes = source.read(s.ref, s.length);
                if (bytes.length != s.length || !ReceiveAssets.digest(bytes).equals(s.hash))
                    throw new IOException("게시 기록 불일치");
                if (s.kind.equals("STATION") && areas.isEmpty()) throw new IOException("승인된 행정구역 대응표 미설정");
                reports.put(s.id, AssetCsv.validate(bytes, s.kind, permission.region(), areas, s.rows));
            }
        } catch (IOException e) {
            db.sql(
                            "update asset_submission set read_failures=read_failures+1 where submission_id=? and next_attempt_at=? and status='VALIDATING'")
                    .params(id, lease.get())
                    .update();
            throw e;
        }
        boolean valid = reports.values().stream().allMatch(r -> r.problems().isEmpty());
        tx.executeWithoutResult(t -> {
            if (db.sql(
                                    "update asset_submission set status=?,next_attempt_at=null where submission_id=? and status='VALIDATING' and next_attempt_at=?")
                            .params(valid ? "READY" : "INVALID", id, lease.get())
                            .update()
                    != 1) return;
            reports.forEach((stage, report) -> {
                if (valid) {
                    for (var row : report.rows()) {
                        String key = row.values().get("devicePublicKey");
                        db.sql(
                                        "insert into asset_row(row_id,stage_id,line_no,source_key,device_key_hash,validated_data,status) values(?,?,?,?,?,cast(? as jsonb),'VALID')")
                                .param(numbers.nextUuid().toString())
                                .param(stage)
                                .param(row.line())
                                .param(row.key())
                                .param(
                                        key == null
                                                ? null
                                                : ReceiveAssets.digest(
                                                        Base64.getDecoder().decode(key)))
                                .param(json.writeValueAsString(row.values()))
                                .update();
                    }
                } else {
                    Map<Integer, List<AssetCsv.Problem>> issues = new TreeMap<>();
                    for (var issue : report.problems())
                        issues.computeIfAbsent(Math.max(2, issue.line()), k -> new ArrayList<>())
                                .add(issue);
                    issues.forEach((line, problems) -> db.sql(
                                    "insert into asset_row(row_id,stage_id,line_no,status,reason_code,final_proof) values(?,?,?,'INVALID',?,?)")
                            .params(
                                    numbers.nextUuid().toString(),
                                    stage,
                                    line,
                                    problems.getFirst().reason(),
                                    json.writeValueAsString(problems))
                            .update());
                }
            });
        });
    }
}
