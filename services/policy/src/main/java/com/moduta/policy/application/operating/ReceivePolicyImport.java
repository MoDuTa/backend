package com.moduta.policy.application.operating;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-18 기존 정책 초안 접수 */
@Service
public class ReceivePolicyImport {
    private final JdbcClient jdbc;
    private final IdempotentExecutor keys;
    private final ObjectWriter writer;

    public ReceivePolicyImport(JdbcClient jdbc, IdempotentExecutor keys, JsonMapper json) {
        this.jdbc = jdbc;
        this.keys = keys;
        this.writer = json.writer().with(JsonNodeFeature.WRITE_PROPERTIES_SORTED);
    }

    public IdempotentResponse execute(IdempotencyKey key, JsonNode request) {
        // 공통 인증 필터가 지역 토큰과 대조한 지자체로만 접수한다.
        var draft = PolicyImport.parse(request, key.tenantId(), writer);
        return keys.execute("API-POL-20", key, draft, () -> receive(draft));
    }

    private record Receipt(long sourceRevision, String importStatus) {}

    private IdempotentResponse receive(PolicyImport draft) {
        // 멱등 키와 초안을 한 트랜잭션에 넣고 상태 반영·확정과 같은 관할 잠금을 쓴다.
        jdbc.sql("SELECT pg_advisory_xact_lock(24017,?)")
                .param(Integer.parseInt(draft.tenantId()))
                .query()
                .singleRow();
        if (!received(draft)) {
            checkReady(draft);
            checkCorrection(draft);
            jdbc.sql("""
                    INSERT INTO policy_import(tenant_id,source_revision,ready_applied_no,sources)
                    VALUES (?,?,?,CAST(? AS jsonb))
                    """)
                    .params(draft.tenantId(), draft.sourceRevision(), draft.readyAppliedNo(), draft.sources())
                    .update();
        }
        return IdempotentResponse.confirmed(200, ApiResponse.of(new Receipt(draft.sourceRevision(), "PENDING")));
    }

    // 키가 바뀌거나 만료된 뒤에도 이미 받은 차수는 최초 결과만 돌려준다.
    private boolean received(PolicyImport draft) {
        var same = jdbc.sql("""
                SELECT ready_applied_no=? AND sources=CAST(? AS jsonb)
                FROM policy_import WHERE tenant_id=? AND source_revision=?
                """)
                .params(draft.readyAppliedNo(), draft.sources(), draft.tenantId(), draft.sourceRevision())
                .query(Boolean.class)
                .optional();
        if (same.isEmpty()) return false;
        if (!same.get()) throw POL_IMPORT_CONFLICT.failure();
        return true;
    }

    private void checkReady(PolicyImport draft) {
        record State(long applied, boolean open, boolean pending, boolean ended) {}
        try {
            var state = jdbc.sql("""
                    SELECT applied_no,is_import_open,is_end_pending,ended_at IS NOT NULL
                    FROM tenant_snapshot WHERE tenant_id=? FOR SHARE
                    """)
                    .param(draft.tenantId())
                    .query((r, n) -> new State(r.getLong(1), r.getBoolean(2), r.getBoolean(3), r.getBoolean(4)))
                    .optional()
                    .orElseThrow(POL_TENANT_STATUS_UNAVAILABLE::failure);
            if (state.ended()) throw POL_TENANT_NOT_SAVABLE.failure();
            if (state.pending() || state.applied() == 0) throw POL_TENANT_STATUS_UNAVAILABLE.failure();
            if (!state.open() || state.applied() != draft.readyAppliedNo()) throw POL_TENANT_NOT_SAVABLE.failure();
        } catch (DataAccessException e) {
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        }
    }

    private void checkCorrection(PolicyImport draft) {
        // 최초 전체 대상 명단은 수신부에 없다. 이후 차수에서는 직전 최신본의 모든 조합이 필요하다.
        jdbc.sql("""
                SELECT p.source_revision, EXISTS (
                    SELECT s->>'legacyOrgId',s->>'sourceSystemId' FROM jsonb_array_elements(p.sources) s
                    EXCEPT
                    SELECT s->>'legacyOrgId',s->>'sourceSystemId' FROM jsonb_array_elements(CAST(? AS jsonb)) s)
                FROM latest_policy_import l JOIN policy_import p USING (tenant_id,source_revision)
                WHERE l.tenant_id=?
                """)
                .params(draft.sources(), draft.tenantId())
                .query((r, n) -> {
                    if (r.getLong(1) > draft.sourceRevision()) throw POL_IMPORT_CONFLICT.failure();
                    return r.getBoolean(2);
                })
                .optional()
                .ifPresent(missing -> {
                    if (missing) throw POL_INVALID_INPUT.failure();
                });
    }
}
