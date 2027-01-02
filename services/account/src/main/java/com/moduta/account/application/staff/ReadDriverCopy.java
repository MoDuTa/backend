package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-ACC-28 배송기사 사본 대조용 조회. 단건은 EV-ACC-05와 같은 시점의 항목을 돌려준다. */
@Service
@RequiredArgsConstructor
public class ReadDriverCopy {
    private final JdbcClient jdbc;
    private final StaffEvents events;

    public record Version(String driverId, long accountVersion) {}

    public record Page(List<Version> items, @Nullable String next) {}

    public Page execute(String tenant, @Nullable String after, int size) {
        if (size < 1 || size > 1000) throw ACC_INVALID_REQUEST.failure();
        var rows = jdbc.sql("""
            SELECT account_id,state_version FROM account WHERE tenant_id=? AND role_code='DRIVER'
            AND account_id>? ORDER BY account_id LIMIT ?
            """)
                .params(tenant, after == null ? "" : after, size + 1)
                .query((r, n) -> new Version(r.getString(1), r.getLong(2)))
                .list();
        return rows.size() > size
                ? new Page(rows.subList(0, size), rows.get(size - 1).driverId())
                : new Page(rows, null);
    }

    public StaffEvents.Driver execute(String tenant, String driverId) {
        return events.snapshot(driverId, tenant);
    }
}
