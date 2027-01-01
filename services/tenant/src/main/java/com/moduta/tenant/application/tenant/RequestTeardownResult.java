package com.moduta.tenant.application.tenant;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.*;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-12 정리 확인. EV-TNT-08은 철거 명령을 재발행하지 않는다. */
@Service
@RequiredArgsConstructor
public class RequestTeardownResult {
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final Outbox outbox;

    @Value("${moduta.tenant.teardown-result-wait}")
    private Duration wait;

    private record Job(String tenant, String id) {}

    private record Original(UUID eventId, boolean due) {}

    record Request(String tenantId, String jobId, String jobType, OffsetDateTime requestedAt) {}

    @Transactional
    public void execute() {
        if (wait.isNegative() || wait.isZero()) throw new IllegalStateException("철거 결과 대기 시간은 양수여야 합니다");
        var now = time.now();
        var due = Timestamp.from(now.minus(wait));
        var jobs = jdbc.sql("""
            SELECT j.tenant_id,j.job_id FROM infrastructure_job j
            WHERE j.job_type='TEARDOWN' AND j.status='WAITING' AND j.requested_at<=?
              AND EXISTS (SELECT FROM decommission_check_history d
                WHERE d.tenant_id=j.tenant_id AND d.job_id=j.job_id AND d.check_type='FINAL')
              AND NOT EXISTS (SELECT FROM outbox_event o WHERE o.tenant_id=j.tenant_id
                AND o.event_type='EV-TNT-08' AND o.payload->>'jobId'=j.job_id
                AND (o.status<>'SENT' OR o.sent_at IS NULL OR o.sent_at>?))
            ORDER BY j.requested_at,j.tenant_id LIMIT 100 FOR UPDATE OF j SKIP LOCKED
            """)
                .params(due, due)
                .query((r, n) -> new Job(r.getString(1), r.getString(2)))
                .list();
        for (var job : jobs) {
            // 잠금을 얻기 전에 다른 Pod가 만든 요청이 있을 수 있어 새 문장에서 원본을 확인한다.
            var existing = jdbc.sql("""
                SELECT event_id,status='SENT' AND sent_at<=? AS due FROM outbox_event
                WHERE tenant_id=? AND event_type='EV-TNT-08' AND payload->>'jobId'=? FOR UPDATE
                """)
                    .params(due, job.tenant(), job.id())
                    .query((r, n) -> new Original(r.getObject("event_id", UUID.class), r.getBoolean("due")))
                    .optional();
            if (existing.isPresent()) {
                if (existing.get().due()) outbox.resend(existing.get().eventId());
            } else {
                outbox.add(OutboxEvent.of(
                                new EventType<>("EV-TNT-08", 1, Request.class),
                                "deployment-result-resend-requested",
                                job.tenant(),
                                new Request(job.tenant(), job.id(), "TEARDOWN", now.atOffset(ZoneOffset.ofHours(9))))
                        .withTenant(new TenantId(job.tenant()))
                        .withOccurredAt(now));
            }
        }
    }
}
