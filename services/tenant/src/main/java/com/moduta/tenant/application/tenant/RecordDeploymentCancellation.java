package com.moduta.tenant.application.tenant;

import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-19 운영 중지·종료 예정 적용 E4. 배포 결과와 독립적으로 요청별 최초 회신만 저장한다. */
@Service
@RequiredArgsConstructor
public class RecordDeploymentCancellation {
    private final JdbcClient jdbc;

    @Transactional
    public void execute(
            String id, String job, UUID request, String result, @Nullable String reason, OffsetDateTime checkedAt) {
        jdbc.sql("""
            UPDATE deployment_cancel_request r SET result=?,failure_reason=?,checked_at=?
            FROM infrastructure_job j
            WHERE j.tenant_id=? AND j.job_id=? AND j.job_type='DEPLOY'
              AND r.job_id=j.job_id AND r.request_event_id=? AND r.result IS NULL
            """)
                .param(result)
                .param(reason)
                .params(checkedAt, id, job, request)
                .update();
    }
}
