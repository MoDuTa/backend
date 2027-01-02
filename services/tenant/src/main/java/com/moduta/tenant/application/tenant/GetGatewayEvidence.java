package com.moduta.tenant.application.tenant;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.domain.tenant.GatewayEvidence;
import com.moduta.tenant.domain.tenant.GatewayEvidence.*;
import com.moduta.tenant.domain.tenant.RentalHandoverCheck;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-12 정리 확인. 지정한 증빙의 이력을 읽는다. 유효성은 현재 대조 근거로 matches를 호출해 확인한다. */
@Service
@RequiredArgsConstructor
public class GetGatewayEvidence {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final GetRentalHandoverCheck rental;
    private final DatabaseTime time;

    // 두 조회 사이에 갱신·무효화가 끼어도 같은 시점의 자료로 대조한다.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<GatewayEvidence> execute(String tenantId, long endAppliedNo, String evidenceId) {
        // 현재 DB에서 확인되는 모순만 거른다. 별도 미배포 증빙을 대신하지 않는다.
        return jdbc.sql("""
                SELECT e.*, (e.verification_type='NEVER_DEPLOYED'
                  AND t.termination_type='CANCEL_REGISTRATION'
                  AND EXISTS (SELECT FROM infrastructure_job j WHERE j.tenant_id=t.tenant_id
                    AND j.job_id=t.current_deployment_job_id AND j.job_type='DEPLOY')
                  AND NOT EXISTS (SELECT FROM infrastructure_job j
                    LEFT JOIN deployment_cancel_request c ON c.job_id=j.job_id
                    WHERE j.tenant_id=t.tenant_id AND j.job_type='DEPLOY'
                      AND (j.status IN ('WAITING','COMPLETED') OR c.result='ALREADY_COMPLETED'
                        OR (c.request_event_id IS NOT NULL AND c.result IS NULL)
                        OR (j.cancel_requested_at IS NOT NULL AND NOT EXISTS (
                          SELECT FROM deployment_cancel_request first_request
                          WHERE first_request.job_id=j.job_id AND first_request.requested_at=j.cancel_requested_at))))
                  AND NOT EXISTS (SELECT FROM status_delivery_ack a
                    WHERE a.tenant_id=t.tenant_id AND a.ack_at IS NOT NULL)
                ) AS consistent_with_non_deployment
                FROM tenant t
                JOIN status_history h ON h.tenant_id=t.tenant_id AND h.applied_no=t.applied_status_change_no
                JOIN gateway_evidence e ON e.history_id=h.history_id
                WHERE t.tenant_id=? AND h.applied_no=? AND e.evidence_id=?
                  AND t.operation_status='ENDED' AND h.operation_status='ENDED'
                """)
                .params(tenantId, endAppliedNo, evidenceId)
                .query((r, n) -> {
                    var key = new Key(tenantId, endAppliedNo, evidenceId, r.getObject("verify_round", Long.class));
                    var verified = r.getTimestamp("verified_at");
                    var invalidated = r.getTimestamp("invalidated_at");
                    var completion = verified == null
                            ? null
                            : new Completion(
                                    Type.valueOf(r.getString("verification_type")),
                                    r.getString("observation_id"),
                                    r.getString("deployment_evidence_id"),
                                    List.of(json.readValue(r.getString("gateway_results"), Pod[].class)),
                                    verified.toInstant());
                    boolean consistent = completion != null
                            && invalidated == null
                            && (key.verifyRound() != null || r.getBoolean("consistent_with_non_deployment"))
                            && matchesRental(key, completion);
                    return new GatewayEvidence(
                            r.getLong("gateway_check_id"),
                            key,
                            consistent,
                            completion,
                            invalidated == null
                                    ? null
                                    : new Invalidation(
                                            Reason.valueOf(r.getString("invalidation_reason")),
                                            invalidated.toInstant()));
                })
                .optional();
    }

    private boolean matchesRental(Key key, Completion completion) {
        var check = rental.execute(key.tenantId(), key.endAppliedNo()).orElse(null);
        if (check == null) return false;
        // 갱신 실패 뒤에도 직전 차수의 확인 시각은 남는다. 미배포와 모순되는 기록이다.
        if (completion.type() == Type.NEVER_DEPLOYED) return check.rentalCheckedAt() == null;
        return check.freshAt(time.now()) && matchesVerification(key, completion, check);
    }

    // API-TNT-34는 나머지 조건을 모두 확인한 뒤에만 단순 만료를 구별한다.
    static boolean matchesVerification(Key key, Completion completion, RentalHandoverCheck check) {
        if (check.rentalCheckedAt() == null || !check.usableAt(check.rentalCheckedAt())) return false;
        var v = check.verification();
        if (v == null
                || v.switchedAt() == null
                || !Long.valueOf(v.verifyRound()).equals(key.verifyRound())) return false;
        if (completion.results().stream()
                .anyMatch(p -> OffsetDateTime.parse(p.checkedAt()).toInstant().isBefore(v.switchedAt()))) return false;

        // 같은 차수에서도 회원 연결·시민 조회 가능 여부가 바뀔 수 있다.
        return switch (completion.type()) {
            case WITH_HISTORY -> v.hasViewableRides();
            case ZERO_HISTORY -> v.sourceCount() == 0 && !v.hasLinkedRides();
            case WITHDRAWN_ONLY -> v.sourceCount() > 0 && !v.hasLinkedRides();
            case EXPIRED_ONLY -> v.hasLinkedRides() && !v.hasViewableRides();
            case NEVER_DEPLOYED -> false;
        };
    }
}
