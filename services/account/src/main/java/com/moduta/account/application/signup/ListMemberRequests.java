package com.moduta.account.application.signup;

import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-29 이관 회원 일괄 등록 P4 회원의 계정 요청 번호 조회. */
@Service
@RequiredArgsConstructor
public class ListMemberRequests {
    private final JdbcClient jdbc;

    public record Result(String userId, String tenantId, List<String> accountRequestIds) {}

    @Transactional(readOnly = true)
    public Result execute(String tenantId, String userId) {
        var ids = jdbc.sql("""
                SELECT r.request_id
                FROM migration_request r
                JOIN migration_source s USING (tenant_id, source_id, account_id)
                JOIN account a ON a.account_id = r.account_id
                WHERE r.tenant_id = ? AND r.account_id = ?
                  AND a.role_code = 'CITIZEN' AND a.status <> 'WITHDRAWN'
                  AND r.status = 'REGISTERED' AND r.hold_reason IS NULL AND NOT s.is_closed
                ORDER BY r.request_id
                """)
                .params(tenantId, userId.toLowerCase(Locale.ROOT))
                .query(String.class)
                .list();
        return new Result(userId, tenantId, ids);
    }
}
