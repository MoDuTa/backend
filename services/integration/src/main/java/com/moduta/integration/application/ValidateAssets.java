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
        boolean correction = stages.size() == 2
                && stages.stream().anyMatch(stage -> stage.rows > 0)
                && db.sql(
                                "select kind='DATASET' and previous_id is not null and correction_ref is not null from asset_submission where submission_id=?")
                        .param(id)
                        .query(Boolean.class)
                        .single();
        Map<String, AssetCsv.Report> reports = new LinkedHashMap<>();
        try {
            for (var s : stages) {
                byte[] bytes = source.read(s.ref, s.length);
                if (bytes.length != s.length || !ReceiveAssets.digest(bytes).equals(s.hash))
                    throw new IOException("게시 기록 불일치");
                if (s.kind.equals("STATION") && s.rows > 0 && areas.isEmpty())
                    throw new IOException("승인된 행정구역 대응표 미설정");
                var report = AssetCsv.validate(bytes, s.kind, permission.region(), areas, s.rows, correction);
                if (correction && !report.rows().isEmpty()) {
                    var registered = new HashSet<>(db.sql("""
                 select distinct r.source_key from asset_submission a join source_config cfg using(config_id)
                 join source_config prior on prior.source_system_id=cfg.source_system_id and prior.legacy_org_id=a.legacy_org_id
                 join asset_submission b on b.config_id=prior.config_id join asset_stage st on st.submission_id=b.submission_id
                 join asset_row r on r.stage_id=st.stage_id
                 where a.submission_id=:id and st.kind=:kind and r.status='SUCCESS' and r.source_key in (select jsonb_array_elements_text(cast(:keys as jsonb)))
                 """)
                            .param("id", id)
                            .param("kind", s.kind)
                            .param(
                                    "keys",
                                    json.writeValueAsString(report.rows().stream()
                                            .map(AssetCsv.Row::key)
                                            .toList()))
                            .query(String.class)
                            .list());
                    if (!registered.isEmpty())
                        report = new AssetCsv.Report(
                                List.of(),
                                report.rows().stream()
                                        .filter(row -> registered.contains(row.key()))
                                        .map(row -> new AssetCsv.Problem(row.line(), "sourceKey", "ALREADY_REGISTERED"))
                                        .toList());
                }
                reports.put(s.id, report);
            }
        } catch (IOException e) {
            failed(id, lease.get(), true);
            throw e;
        }
        boolean valid = reports.values().stream().allMatch(r -> r.problems().isEmpty());
        try {
            tx.executeWithoutResult(t -> {
                if (db.sql(
                                        "update asset_submission set status=?,next_attempt_at=null where submission_id=? and status='VALIDATING' and next_attempt_at=?")
                                .params(valid ? "READY" : "INVALID", id, lease.get())
                                .update()
                        != 1) return;
                reports.forEach((stage, report) -> {
                    if (valid) {
                        if (report.rows().isEmpty())
                            db.sql("update asset_stage set status='SKIPPED' where stage_id=? and row_count=0")
                                    .param(stage)
                                    .update();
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
                        String kind = stages.stream()
                                .filter(v -> v.id.equals(stage))
                                .findFirst()
                                .orElseThrow()
                                .kind;
                        Set<Integer> invalid = new HashSet<>();
                        for (var issue : report.problems()) {
                            if (issue.line() > 1 && invalid.add(issue.line()))
                                db.sql(
                                                "insert into asset_row(row_id,stage_id,line_no,status,reason_code) values(?,?,?,'INVALID',?)")
                                        .params(numbers.nextUuid().toString(), stage, issue.line(), issue.reason())
                                        .update();
                            db.sql(
                                            "insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,file_kind,line_no,field_name,action_status,required_evidence,is_correction,opened_at) values(?,'SUBMISSION',?,?,?,'ITG_SCHEMA_INVALID',?,?,?,'NEEDED','SOURCE_VERSION',false,clock_timestamp()) on conflict do nothing")
                                    .params(
                                            numbers.nextUuid().toString(),
                                            id,
                                            issue.reason(),
                                            ReceiveAssets.digest(json.writeValueAsBytes(List.of(stage, issue))),
                                            kind,
                                            issue.line(),
                                            issue.column())
                                    .update();
                        }
                    }
                });
            });

        } catch (org.springframework.dao.DataAccessException e) {
            failed(id, lease.get(), false);
            throw e;
        }
    }

    private void failed(String id, OffsetDateTime lease, boolean read) {
        String column = read ? "read_failures" : "save_failures";
        tx.executeWithoutResult(t -> {
            boolean exhausted = db.sql("""
 update asset_submission set cnt=cnt+1,
 status=case when cnt>=10 then 'INVALID' else 'VALIDATING' end,
 next_attempt_at=case when cnt<10 then clock_timestamp()+case cnt when 0 then interval '1 second' when 1 then interval '5 seconds' when 2 then interval '30 seconds' else interval '5 minutes' end end
 where submission_id=? and next_attempt_at=? and status='VALIDATING'
  returning status='INVALID'
 """.replace("cnt", column))
                    .params(id, lease)
                    .query(Boolean.class)
                    .optional()
                    .orElse(false);
            if (exhausted)
                db.sql(
                                "insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,action_status,required_evidence,is_correction,opened_at) values(?,'SUBMISSION',?,'VALIDATION',?,?,'NEEDED','SERVICE_RECORD',false,now()) on conflict do nothing")
                        .params(
                                numbers.nextUuid().toString(),
                                id,
                                column,
                                read ? "ITG_FILE_READ_FAILED" : "ITG_VALIDATION_WRITE_UNKNOWN")
                        .update();
        });
    }
}
