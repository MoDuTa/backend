package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-11 관리자 계정 발급·F-ACC-13 관리자 계정 변경으로 발행한 EV-ACC-08의 현재 상태를 제공한다. */
@Service
@RequiredArgsConstructor
public class ListBillingOperators {
    // API-ACC-64 상한은 Billing과 합의하기 전까지 제안값을 적용한다.
    private static final int MAX_SIZE = 1000;
    private final JdbcClient jdbc;

    public record Operator(String accountId, String status, long stateVersion) {}

    public record Page(List<Operator> items, @Nullable String next) {}

    @Transactional(readOnly = true)
    public Page execute(@Nullable String after, int size) {
        if (size < 1 || size > MAX_SIZE) throw ACC_INVALID_REQUEST.failure();
        var rows = jdbc.sql("""
            SELECT account_id, status, state_version FROM account
            WHERE role_code='BILLING_OPERATOR' AND tenant_id IS NULL
              AND status IN ('ACTIVE','STOPPED') AND account_id > ?
            ORDER BY account_id LIMIT ?
            """)
                .params(after == null ? "" : after, size + 1)
                .query((row, n) -> new Operator(
                        row.getString("account_id"), row.getString("status"), row.getLong("state_version")))
                .list();
        return rows.size() > size
                ? new Page(rows.subList(0, size), rows.get(size - 1).accountId())
                : new Page(rows, null);
    }
}
