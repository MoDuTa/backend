package com.moduta.tenant.application.tenant;

import com.moduta.tenant.domain.tenant.GatewayEvidence.*;
import java.sql.Timestamp;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-12 정리 확인. EV-INF-04·05는 도착 순서와 무관하게 한 종료 건의 증빙 번호로 합친다. */
@Service
@RequiredArgsConstructor
public class RecordGatewayEvidence {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    @Transactional
    public void execute(Key key, Report report) {
        var current = jdbc.sql("""
                SELECT h.history_id FROM tenant t JOIN status_history h
                  ON h.tenant_id=t.tenant_id AND h.applied_no=t.applied_status_change_no
                WHERE t.tenant_id=? AND h.applied_no=? AND t.operation_status='ENDED'
                  AND h.operation_status='ENDED' FOR UPDATE OF t
                """)
                .params(key.tenantId(), key.endAppliedNo())
                .query(Long.class)
                .optional();
        if (current.isEmpty()) return;

        switch (report) {
            case Completion completed ->
                jdbc.sql("""
                    INSERT INTO gateway_evidence(history_id,evidence_id,verify_round,verification_type,
                      observation_id,deployment_evidence_id,gateway_results,verified_at)
                    VALUES (?,?,?,?,?,?,?::jsonb,?)
                    ON CONFLICT (history_id,evidence_id) DO NOTHING
                    """)
                        .params(current.get(), key.evidenceId())
                        .param(key.verifyRound())
                        .params(completed.type().name(), completed.observationId())
                        .param(completed.deploymentEvidenceId())
                        .params(json.writeValueAsString(completed.results()), Timestamp.from(completed.verifiedAt()))
                        .update();
            // 현재 Rental 차수와 관측 자료가 없어도 먼저 무효화한다. 이미 저장한 완료 내용은 유지한다.
            case Invalidation invalid ->
                jdbc.sql("""
                    INSERT INTO gateway_evidence(history_id,evidence_id,verify_round,verification_type,
                      invalidation_reason,invalidated_at) VALUES (?,?,?,?,?,?)
                    ON CONFLICT (history_id,evidence_id) DO UPDATE
                      SET invalidation_reason=excluded.invalidation_reason, invalidated_at=excluded.invalidated_at
                      WHERE gateway_evidence.invalidated_at IS NULL
                    """)
                        .params(current.get(), key.evidenceId())
                        .param(key.verifyRound())
                        .param(key.verifyRound() == null ? Type.NEVER_DEPLOYED.name() : null)
                        .params(invalid.reason().name(), Timestamp.from(invalid.invalidatedAt()))
                        .update();
        }
    }
}
