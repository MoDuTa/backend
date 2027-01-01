package com.moduta.billing.domain.notice;

import com.moduta.common.tenant.TenantStatus;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 운영 중지·종료 한 번에 대한 보유자 알림 작업(ERD 3.20). */
@Repository
@RequiredArgsConstructor
public class ClosureNoticeJobRepository {

    private final JdbcClient jdbc;

    /** 지자체의 적용 번호마다 한 건만 저장한다. 0이면 이미 있다. */
    public int insertIfAbsent(String tenantId, long appliedNo, TenantStatus noticeStatus) {
        return jdbc.sql("""
                INSERT INTO closure_notice_job (tenant_id, applied_no, notice_status) VALUES (:tenantId, :appliedNo, :status)
                ON CONFLICT (tenant_id, applied_no) DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("appliedNo", appliedNo)
                .param("status", noticeStatus.name())
                .update();
    }

    /** 부를 때마다 순서를 섞는다. 오래 걸리거나 계속 실패하는 작업이 늘 앞에 서서 나머지를 막지 않게 한다. */
    public List<ClosureNoticeJob> findRunning() {
        return jdbc.sql("""
                SELECT tenant_id, applied_no, last_user_id, created_at FROM closure_notice_job
                WHERE job_status = 'RUNNING' ORDER BY random()
                """)
                .query((rs, row) -> new ClosureNoticeJob(
                        rs.getString("tenant_id"),
                        rs.getLong("applied_no"),
                        rs.getString("last_user_id"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    /**
     * 묶음 하나를 맡는다. 다른 쪽이 그 자리에서 먼저 나아갔거나 작업이 끝났으면 0
     *
     * @param next 이 묶음을 처리한 뒤의 자리
     * @param finishedAt 마지막 묶음이면 작업을 끝낼 시각. 남은 회원이 있으면 null
     */
    public int advanceIfUnchanged(ClosureNoticeJob job, ClosureNoticeJob next, @Nullable OffsetDateTime finishedAt) {
        return jdbc.sql("""
                UPDATE closure_notice_job SET last_user_id = :next, job_status = :status, finished_at = :finishedAt
                WHERE tenant_id = :tenantId AND applied_no = :appliedNo AND job_status = 'RUNNING'
                  AND last_user_id IS NOT DISTINCT FROM :last
                """)
                .param("tenantId", job.tenantId())
                .param("appliedNo", job.appliedNo())
                .param("last", job.lastUserId())
                .param("next", next.lastUserId())
                .param("status", finishedAt == null ? "RUNNING" : "DONE")
                .param("finishedAt", finishedAt)
                .update();
    }

    /** 남은 회원에게 보내지 않고 끝낸다(F-BIL-22 E2). 이미 끝났으면 0 */
    public int stopIfRunning(ClosureNoticeJob job, OffsetDateTime finishedAt) {
        return jdbc.sql("""
                UPDATE closure_notice_job SET job_status = 'STOPPED', finished_at = :finishedAt
                WHERE tenant_id = :tenantId AND applied_no = :appliedNo AND job_status = 'RUNNING'
                """)
                .param("tenantId", job.tenantId())
                .param("appliedNo", job.appliedNo())
                .param("finishedAt", finishedAt)
                .update();
    }
}
