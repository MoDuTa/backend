package com.moduta.station.domain.station;

import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STN-05·10 일괄 등록 접수와 재개 요청 저장. */
@Repository
@RequiredArgsConstructor
public class StationImportReceiptRepository {
    private final JdbcClient jdbc;

    public String hashBody(String body) {
        return jdbc.sql("select encode(sha256(convert_to(cast(? as jsonb)::text,'UTF8')),'hex')")
                .param(body)
                .query(String.class)
                .single();
    }

    public void lockJob(String job) {
        jdbc.sql("select pg_advisory_xact_lock(hashtext(?))")
                .param(job)
                .query((r, i) -> true)
                .single();
    }

    public int insertJob(String job, String submission, String stage, int count) {
        return jdbc.sql(
                        "insert into import_job(job_id,submission_id,stage,batch_count,received_at) values(?,?,?,?,now()) on conflict do nothing")
                .params(job, submission, stage, count)
                .update();
    }

    public void startReceiving(String job) {
        jdbc.sql("insert into import_attempt(job_id,resume_seq,status,accepted_at) values(?,0,'RECEIVING',now())")
                .param(job)
                .update();
    }

    public boolean matchesJob(String job, String stage, String submission, int count) {
        return jdbc.sql(
                        "select exists(select from import_job where job_id=? and stage=? and submission_id=? and batch_count=?)")
                .params(job, stage, submission, count)
                .query(Boolean.class)
                .single();
    }

    public void insertBatch(String job, int batch, String hash) {
        jdbc.sql("insert into import_batch(job_id,batch_no,body_hash,received_at) values(?,?,?,now())")
                .params(job, batch, hash)
                .update();
    }

    public int insertRows(String job, int batch, String stage, String rows) {
        return jdbc.sql("""
insert into import_row(job_id,batch_no,row_no,source_key,target_station_id,action,source_fields)
select ?,?,(item->>'rowNo')::int,item->>'sourceKey',item->>'stationId',item->>'action',case when ?='STATION' then item end
from jsonb_array_elements(cast(? as jsonb)) item on conflict do nothing
""").params(job, batch, stage, rows).update();
    }

    public int countBatches(String job) {
        return jdbc.sql("select count(*) from import_batch where job_id=?")
                .param(job)
                .query(Integer.class)
                .single();
    }

    public void initializeResults(String job) {
        jdbc.sql(
                        "insert into import_result(job_id,resume_seq,row_no) select job_id,0,row_no from import_row where job_id=?")
                .param(job)
                .update();
    }

    public void markReady(String job) {
        jdbc.sql("update import_attempt set status='READY' where job_id=? and resume_seq=0")
                .param(job)
                .update();
    }

    public Optional<String> findStage(String job) {
        return jdbc.sql("select stage from import_job where job_id=?")
                .param(job)
                .query(String.class)
                .optional();
    }

    public Optional<String> findBatchHash(String job, long seq) {
        return jdbc.sql("select body_hash from import_batch where job_id=? and batch_no=?")
                .params(job, seq)
                .query(String.class)
                .optional();
    }

    public List<String> resumeKeys(String job, long seq) {
        return jdbc.sql(
                        "select source_key from import_result join import_row using(job_id,row_no) where job_id=? and resume_seq=?")
                .params(job, seq)
                .query(String.class)
                .list();
    }

    public long latestSequence(String job) {
        return jdbc.sql("select max(resume_seq) from import_attempt where job_id=?")
                .param(job)
                .query(Long.class)
                .single();
    }

    public String latestStatus(String job) {
        return jdbc.sql("select status from import_attempt where job_id=? order by resume_seq desc limit 1")
                .param(job)
                .query(String.class)
                .single();
    }

    public List<Map.Entry<String, String>> latestFailures(String job) {
        return jdbc.sql("""
 select r.source_key,coalesce(r.target_station_id,r.source_key) from import_row r join lateral
 (select status from import_result where job_id=r.job_id and row_no=r.row_no order by resume_seq desc limit 1) t on true
 where job_id=? and t.status='FAILED'
 """)
                .param(job)
                .query((r, i) -> Map.entry(r.getString(1), r.getString(2)))
                .list();
    }

    public void insertAttempt(String job, long seq) {
        jdbc.sql("insert into import_attempt(job_id,resume_seq,status,accepted_at) values(?,?,'READY',now())")
                .params(job, seq)
                .update();
    }

    public void initializeResume(String job, long seq, Set<String> keys) {
        jdbc.sql(
                        "insert into import_result(job_id,resume_seq,row_no) select job_id,:seq,row_no from import_row where job_id=:job and source_key in (:keys)")
                .param("job", job)
                .param("seq", seq)
                .param("keys", keys)
                .update();
    }
}
