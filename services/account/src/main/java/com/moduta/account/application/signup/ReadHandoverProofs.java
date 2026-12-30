package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-29 이관 회원 일괄 등록 P3. 인수 당시 결과와 최신 안내 명단은 서로 다른 증빙이다. */
@Service
@RequiredArgsConstructor
public class ReadHandoverProofs {
    private final JdbcClient jdbc;

    public record Result(String tenantId, long endAppliedNo, List<Scope> scopes) {}

    public record Scope(
            String legacyOrgId,
            String migrationRef,
            String totalCount,
            List<Item> items,
            @Nullable Guidance guidance) {}

    public record Item(
            String accountRequestId,
            boolean isTakenOver,
            String handoverRef,
            Instant receivedAt,
            String storedResult) {}

    public record Guidance(long listVersion, String totalCount, boolean isVerified) {}

    // 인수나 명단 교체가 중간에 커밋돼도 최초 종료 확인과 같은 시점에서 두 뷰를 읽는다.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result execute(String tenant, long endAppliedNo) {
        requireEnded(tenant, endAppliedNo);
        requireCompleteScope(tenant, endAppliedNo);

        var scopes = jdbc.sql("""
                SELECT legacy_org_id,migration_id,handover_count,list_version,total_count,is_verified
                FROM handover_scope WHERE tenant_id=? AND end_applied_no=?
                ORDER BY legacy_org_id,migration_id
                """)
                .params(tenant, endAppliedNo)
                .query((rs, n) -> new Scope(
                        rs.getString("legacy_org_id"),
                        rs.getString("migration_id"),
                        rs.getString("handover_count"),
                        new ArrayList<>(),
                        rs.getObject("list_version") == null
                                ? null
                                : new Guidance(
                                        rs.getLong("list_version"),
                                        rs.getString("total_count"),
                                        rs.getBoolean("is_verified"))))
                .list();

        // migration_id는 지자체 안에서 유일하다. 인수 0건인 범위도 그대로 둔다.
        var byMigration = new HashMap<String, Scope>();
        for (var scope : scopes) byMigration.put(scope.migrationRef(), scope);
        jdbc.sql("""
                SELECT migration_id,request_id,is_taken_over,handover_ref,received_at,stored_result
                FROM handover_proof WHERE tenant_id=? AND end_applied_no=?
                ORDER BY migration_id,request_id
                """).params(tenant, endAppliedNo).query(rs -> {
            var scope = byMigration.get(rs.getString("migration_id"));
            if (scope == null || rs.getString("request_id").isBlank()) throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
            scope.items()
                    .add(new Item(
                            rs.getString("request_id"),
                            rs.getBoolean("is_taken_over"),
                            rs.getString("handover_ref"),
                            rs.getTimestamp("received_at").toInstant(),
                            rs.getString("stored_result")));
        });
        for (var scope : scopes) {
            if (!scope.totalCount().equals(Integer.toString(scope.items().size())))
                throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
        }
        return new Result(tenant, endAppliedNo, scopes);
    }

    private void requireEnded(String tenant, long endAppliedNo) {
        if (endAppliedNo < 1 || endAppliedNo > 9_007_199_254_740_991L) throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
        long applied = jdbc.sql("SELECT applied_no,ended_at FROM tenant_followup WHERE tenant_id=?")
                .param(tenant)
                .query((rs, n) -> {
                    if (rs.getTimestamp("ended_at") == null) throw ACC_TENANT_NOT_ENDED.failure();
                    return rs.getLong("applied_no");
                })
                .optional()
                .orElseThrow(ACC_MIGRATION_SCOPE_MISMATCH::failure);
        if (applied != endAppliedNo) throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
    }

    private void requireCompleteScope(String tenant, long endAppliedNo) {
        // 기관이나 검사 기록만 남은 경우를 이관 없음으로 답하지 않는다. 과거 검사에는 이관 번호가 없을 수 있다.
        boolean incomplete = jdbc.sql("""
                SELECT EXISTS (
                    SELECT FROM migration_agency a WHERE a.tenant_id=:tenant AND NOT EXISTS (
                        SELECT FROM migration_scope s WHERE s.tenant_id=a.tenant_id AND s.legacy_org_id=a.legacy_org_id)
                    UNION ALL
                    SELECT FROM migration_check c WHERE c.tenant_id=:tenant AND NOT EXISTS (
                        SELECT FROM migration_scope s WHERE s.tenant_id=c.tenant_id AND s.legacy_org_id=c.legacy_org_id
                          AND (c.migration_id IS NULL OR s.migration_id=c.migration_id))
                    UNION ALL
                    SELECT FROM migration_scope s WHERE s.tenant_id=:tenant AND s.end_applied_no<>:end
                )
                """)
                .param("tenant", tenant)
                .param("end", endAppliedNo)
                .query(Boolean.class)
                .single();
        if (incomplete) throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
    }
}
