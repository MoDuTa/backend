package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class ResumeAssets {
    private final JdbcClient db;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    private final AssetPermission permission;

    @Transactional
    public long execute(String submission, String stage, Set<String> keys, String evidence) {
        if (evidence.isBlank() || keys.isEmpty() || keys.size() > 5000)
            throw new IllegalArgumentException("정정 근거와 미등록 행 필요");
        long change = db.sql("select change_no from tenant_state where singleton_id=1")
                .query(Long.class)
                .single();
        permission.lock(change);
        long seq = db.sql(
                        "update asset_submission set status='APPLYING',resume_seq=resume_seq+1,next_attempt_at=null where submission_id=? and status='HELD' and next_attempt_at is null returning resume_seq")
                .param(submission)
                .query(Long.class)
                .single();
        var available = db.sql("""
 select row_id,source_key,coalesce(validated_data->>'stationId',source_key) from asset_row where stage_id=? and status='FAILED' and reason_code is distinct from 'BIK_ROW_KEY_REVOKED' and result_seq is not null order by line_no for update
 """)
                .param(stage)
                .query((r, i) -> List.of(r.getString(1), r.getString(2), r.getString(3)))
                .list();
        Set<String> groups = new HashSet<>();
        for (var row : available) if (keys.contains(row.get(1))) groups.add(row.get(2));
        var selected = available.stream().filter(r -> groups.contains(r.get(2))).toList();
        if (!keys.equals(selected.stream().map(r -> r.get(1)).collect(java.util.stream.Collectors.toSet())))
            throw new IllegalArgumentException("재개 대상 확인");
        String id = numbers.nextUuid().toString();
        db.sql(
                        "insert into asset_resume(submission_id,row_count,resume_id,stage_id,resume_seq,row_set_hash,reason_ref) values(?,?,?,?,?,?,?)")
                .params(
                        submission,
                        keys.size(),
                        id,
                        stage,
                        seq,
                        ReceiveAssets.digest(json.writeValueAsBytes(new TreeSet<>(keys))),
                        evidence)
                .update();
        for (var row : selected)
            db.sql("insert into asset_resume_row(stage_id,resume_id,row_id) values(?,?,?)")
                    .params(stage, id, row.getFirst())
                    .update();
        if (db.sql(
                                "update asset_stage set status='PROCESSING',last_seq=?,timeout_count=0,progress_at=null,confirmed_rows=0,next_check_at=now() where stage_id=? and submission_id=? and status='FINISHED'")
                        .params(seq, stage, submission)
                        .update()
                != 1) throw new IllegalStateException("단계 불일치");
        return seq;
    }
}
