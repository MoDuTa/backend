package com.moduta.account.application.manualcheck;

import static com.moduta.account.application.staff.StaffContacts.requestId;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.staff.StaffAccess;
import com.moduta.account.application.staff.StaffActor;
import com.moduta.common.core.response.PageSlice;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-31 수동 확인 건 조회·배정. 연 시각이 같으면 건 번호로 다음 쪽을 잇는다. */
@Service
@RequiredArgsConstructor
public class ListManualChecks {
    private final StaffAccess access;
    private final JdbcClient jdbc;

    public record Key(Instant openedAt, String manualCheckId) {}

    public record Search(
            @Nullable String kind,
            String status,
            @Nullable String isAssigned,
            @Nullable String assigneeAccountId,
            int size,
            @Nullable Key after) {}

    // StaffAccess가 세션을 확인하면서 계정 행에 공유 잠금을 건다.
    @Transactional
    public PageSlice<ManualCheckSummary, Key> execute(StaffActor actor, Search search) {
        access.require(actor, "ROOT", "ACCOUNT_OPERATOR");
        if (search.size() < 1
                || search.size() > 100
                || !search.status().matches("OPEN|CLOSED")
                || (search.kind() != null
                        && !search.kind().matches("WITHDRAWAL_UNRESOLVED|WITHDRAWAL_CONFLICT|DRIVER_STOP_UNRESOLVED")))
            throw ACC_INVALID_REQUEST.failure();
        var sql = new StringBuilder(ManualCheckSummary.SELECT + ManualCheckSummary.FROM + " WHERE m.status=?");
        var args = new ArrayList<Object>();
        args.add(search.status());
        if (search.kind() != null) {
            sql.append(" AND m.kind=?");
            args.add(search.kind());
        }
        boolean root = actor.role().equals("ROOT");
        if (root && search.isAssigned() != null) {
            sql.append(
                    switch (search.isAssigned()) {
                        case "true" -> " AND m.assignee_id IS NOT NULL";
                        case "false" -> " AND m.assignee_id IS NULL";
                        default -> throw ACC_INVALID_REQUEST.failure();
                    });
        }
        String assignee = root ? search.assigneeAccountId() : actor.id();
        if (assignee != null) {
            sql.append(" AND m.assignee_id=?");
            args.add(requestId(assignee));
        }
        Key after = search.after();
        if (after != null) {
            if (after.openedAt() == null
                    || after.openedAt().isBefore(Instant.EPOCH)
                    || after.openedAt().isAfter(Instant.parse("9999-12-31T23:59:59Z")))
                throw ACC_INVALID_REQUEST.failure();
            sql.append(" AND (m.opened_at,m.manual_check_id)>(?,?)");
            args.add(Timestamp.from(after.openedAt()));
            args.add(requestId(after.manualCheckId()));
        }
        sql.append(" ORDER BY m.opened_at,m.manual_check_id LIMIT ?");
        args.add(search.size() + 1);
        var rows = jdbc.sql(sql.toString())
                .params(args)
                .query((row, n) -> ManualCheckSummary.read(row))
                .list();
        return PageSlice.of(rows, search.size(), r -> new Key(r.openedAt().toInstant(), r.manualCheckId()));
    }
}
