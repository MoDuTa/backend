package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.application.tenant.StatusReservations.KST;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-19 운영 중지·종료 예정 적용. 등록 취소와 중단 실패 후의 별도 시도를 구분한다. */
@Service
@RequiredArgsConstructor
public class RequestDeploymentCancellation {
    private final JdbcClient jdbc;
    private final TenantTransitions transitions;
    private final DatabaseTime time;
    private final Outbox outbox;

    record Cancellation(String tenantId, String jobId, OffsetDateTime requestedAt) {}

    // 예약 적용이 지자체 행을 잠근 상태에서 호출한다.
    void requestIfWaiting(String id, Instant now) {
        jdbc.sql("""
            UPDATE infrastructure_job j SET cancel_requested_at=?
            FROM tenant t
            WHERE t.tenant_id=? AND t.termination_type='CANCEL_REGISTRATION'
              AND j.tenant_id=t.tenant_id AND j.job_id=t.current_deployment_job_id
              AND j.job_type='DEPLOY' AND j.status='WAITING' AND j.cancel_requested_at IS NULL
            RETURNING j.job_id
            """)
                .params(Timestamp.from(now), id)
                .query(String.class)
                .optional()
                .ifPresent(job -> request(id, job, now));
    }

    // 동일 요청의 전송 재시도는 기존 아웃박스가 맡는다. 명시적으로 새 시도를 요청할 때만 호출한다.
    @Transactional
    public void execute(String id, String job, UUID failedRequestEventId) {
        var area = transitions.find(id, true).orElse(null);
        if (area == null || !job.equals(area.job()) || !"ENDED".equals(area.status())) return;
        boolean retryable = jdbc.sql("""
            SELECT EXISTS (
                SELECT 1 FROM infrastructure_job j
                JOIN deployment_cancel_request r ON r.job_id=j.job_id
                WHERE j.tenant_id=? AND j.job_id=? AND j.job_type='DEPLOY'
                  AND j.status='WAITING' AND j.cancel_requested_at IS NOT NULL
                  AND r.request_event_id=? AND r.result='CANCEL_FAILED'
                  AND NOT EXISTS (SELECT 1 FROM deployment_cancel_request other
                      WHERE other.job_id=r.job_id AND other.request_event_id<>r.request_event_id
                        AND (other.result IS DISTINCT FROM 'CANCEL_FAILED' OR other.requested_at>=r.requested_at))
            )
            """)
                .params(id, job, failedRequestEventId)
                .query(Boolean.class)
                .single();
        if (retryable) request(id, job, time.now());
    }

    private void request(String id, String job, Instant now) {
        UUID event = outbox.add(OutboxEvent.of(
                        new EventType<>("EV-TNT-07", 1, Cancellation.class),
                        "deployment-cancel-requested",
                        id,
                        new Cancellation(id, job, now.atOffset(KST)))
                .withTenant(new TenantId(id))
                .withOccurredAt(now));
        jdbc.sql("""
            INSERT INTO deployment_cancel_request(request_event_id,job_id,requested_at)
            VALUES(?,?,?)
            """).params(event, job, Timestamp.from(now)).update();
    }
}
