package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.application.port.BikeAssetEvents;
import com.moduta.bike.domain.DeviceBindings;
import com.moduta.bike.domain.copy.TenantBikeRepository;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-BIK-07 접수가 끝난 작업의 대기 행을 처리하고 행별 결과를 기록한다. */
@Service
@Slf4j
@RequiredArgsConstructor
public class ProcessBikeImports {
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final TenantBikeRepository tenant;
    private final BusinessNumbers ids;
    private final DeviceBindings bindings;
    private final BikeAssetEvents events;
    private final DeploymentNames deployment;
    private final DeviceChanges changes;

    private static final class BlockCheckFailed extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BlockCheckFailed(RuntimeException cause) {
            super(cause);
        }
    }

    private record Work(String job, int row, long seq) {}

    private record Input(String type, byte[] key) {}

    public void execute() {
        var pending = db.sql("""
 select job_id,row_no,resume_seq from bike_import_attempt
 where attempt_status in ('QUEUED','HELD') order by updated_at,job_id,row_no limit 500
 """)
                .query((r, i) -> new Work(r.getString(1), r.getInt(2), r.getLong(3)))
                .list();
        for (var work : pending) {
            try {
                tx.executeWithoutResult(ignored -> write(work));
            } catch (RuntimeException ex) {
                String failure = "BIK_ROW_HELD";
                if (ex instanceof BusinessException b) {
                    if (b.getErrorCode() == BIK_KEY_REVOKED) failure = "BIK_ROW_KEY_REVOKED";
                    if (b.getErrorCode() == BIK_BINDING_CONFLICT) failure = "BIK_PUBLIC_KEY_CONFLICT";
                }
                boolean held = failure.equals("BIK_ROW_HELD");
                finish(work, held ? "HELD" : "FAILED", failure);
                if (held) {
                    log.warn(
                            "자전거 일괄 등록 보류 job={} row={} error={}",
                            work.job,
                            work.row,
                            ex.getClass().getSimpleName());
                    if (ex instanceof BlockCheckFailed
                            || ex instanceof org.springframework.transaction.CannotCreateTransactionException) return;
                }
            }
        }
    }

    private void finish(Work work, String status, String reason) {
        db.sql("""
 update bike_import_attempt set attempt_status=?,failure_reason=?,updated_at=now(),
 finished_at=case when ?='HELD' then null else now() end
 where job_id=? and row_no=? and resume_seq=? and attempt_status in ('QUEUED','HELD')
 """).params(status, reason, status, work.job, work.row, work.seq).update();
    }

    private void write(Work work) {
        boolean blocked;
        try {
            tenant.lockForRegistration();
            blocked = tenant.blocked();
        } catch (RuntimeException ex) {
            // 차단 근거가 불명확하면 이번 회차 전체를 멈춘다. 행별 저장 오류는 해당 행만 보류한다.
            throw new BlockCheckFailed(ex);
        }
        var input = db.sql("""
 select bike_type,source_public_key from bike_import_attempt a join bike_import_row r using(job_id,row_no)
 where job_id=? and row_no=? and resume_seq=? and attempt_status in ('QUEUED','HELD') and r.bike_id is null
 for update of a,r skip locked
 """)
                .params(work.job, work.row, work.seq)
                .query((r, i) -> new Input(r.getString(1), r.getBytes(2)))
                .optional();
        if (input.isEmpty()) return;
        if (blocked) {
            finish(work, "BLOCKED", "BIK_WRITE_BLOCKED");
            return;
        }
        var data = input.get();
        var now = changes.now();
        String key = Base64.getEncoder().encodeToString(data.key);
        for (var owner : bindings.lockOwners("", key)) {
            if (bindings.expire(owner.bikeId(), now)) changes.changed(owner.bikeNo(), now);
        }
        bindings.requireKey(key);
        String id = ids.nextUuid().toString();
        String region = deployment.tenantId().orElseThrow().value();
        long next = db.sql("select nextval('bike_no_seq')").query(Long.class).single();
        String no = String.format(Locale.ROOT, "%s-%06d", region, next);
        db.sql("insert into bike(bike_id,bike_no,bike_type) values(?,?,?)")
                .params(id, no, data.type)
                .update();
        int bound = db.sql("""
 insert into device_binding(binding_id,bike_id,key_fingerprint,public_key,bound_at,change_kind)
 values(?,?,encode(sha256(?),'hex'),?,?,'INITIAL') on conflict do nothing
 """)
                .params(ids.nextUuid().toString(), id, data.key, data.key, now)
                .update();
        if (bound != 1) {
            bindings.requireKey(key);
            throw new IllegalStateException("단말 연결 실패");
        }
        db.sql(
                        "update bike_import_row set bike_id=?,source_public_key=null,updated_at=now() where job_id=? and row_no=?")
                .params(id, work.job, work.row)
                .update();
        db.sql("""
 update bike_import_attempt set attempt_status='SUCCEEDED',started_at=now(),finished_at=now(),failure_reason=null,updated_at=now()
 where job_id=? and row_no=? and resume_seq=?
 """).params(work.job, work.row, work.seq).update();
        events.imported(no, now);
    }
}
