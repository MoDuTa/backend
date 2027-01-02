package com.moduta.account.application.signup;

import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-24 미완료 가입·만료 자료 정리. 원천별 최초 종료 결과를 API-ACC-93과 공유한다. */
@Service
@RequiredArgsConstructor
public class ExpireMigrations {
    private final JdbcClient jdbc;
    private final CloseMigration close;
    private final RecheckRestoredMigrations restored;
    private final TransactionTemplate tx;

    private record Cursor(String tenant, String source, String request) {}

    public void execute() {
        try {
            expireDue();
        } finally {
            // 별개 원천의 만료 처리에 실패해도 원복 직후 중단됐던 건의 복구를 시도한다.
            restored.recover();
        }
    }

    private void expireDue() {
        var cursor = new Cursor("", "", "");
        while (true) {
            var page = jdbc.sql("""
                SELECT s.tenant_id,s.source_id,r.request_id
                FROM migration_source s JOIN tenant_followup f USING(tenant_id)
                LEFT JOIN account a ON a.account_id=s.account_id
                CROSS JOIN LATERAL (
                    SELECT request_id FROM migration_request q WHERE q.tenant_id=s.tenant_id
                      AND q.source_id=s.source_id AND q.status IN ('REGISTERED','WAITING','HELD')
                    UNION ALL SELECT request_id FROM migration_receipt h WHERE h.tenant_id=s.tenant_id
                      AND h.source_id=s.source_id AND h.closed_at IS NULL AND h.first_result<>'REJECTED'
                    LIMIT 1
                ) r
                WHERE (s.tenant_id,s.source_id)>(?,?) AND NOT s.is_closed AND f.service_opened_at IS NOT NULL
                  AND (s.account_id IS NULL OR a.status='FIRST_LOGIN' OR late_retention_held(s))
                  AND statement_timestamp()>=migration_deadline(f.service_opened_at,s.retention_years)
                ORDER BY s.tenant_id,s.source_id LIMIT 100
                """)
                    .params(cursor.tenant(), cursor.source())
                    .query((rs, n) -> new Cursor(rs.getString(1), rs.getString(2), rs.getString(3)))
                    .list();
            if (page.isEmpty()) return;
            for (var row : page) {
                tx.executeWithoutResult(ignored -> {
                    var locked = close.lockSources(row.tenant(), List.of(row.request()));
                    if (locked.containsKey(row.source())) close.expire(row.tenant(), row.source());
                });
            }
            cursor = page.getLast();
        }
    }
}
