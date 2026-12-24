package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.PersonalData;
import com.moduta.common.core.response.PageSlice;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-12 관리자 계정 조회, F-ACC-15 배송기사 계정 조회의 최신 발급순 목록. */
@Service
@RequiredArgsConstructor
public class ListStaff {
    private final StaffAccess access;
    private final StaffEvents events;
    private final JdbcTemplate jdbc;
    private final PersonalData data;

    public record Key(Instant issuedAt, String accountId) {}

    public record Search(
            @Nullable String status,
            @Nullable String name,
            @Nullable String loginId,
            @Nullable String roleCode,
            @Nullable String tenantId,
            int size,
            @Nullable Key after) {
        private void validate(StaffScope scope) {
            if (size < 1
                    || size > 100
                    || (status != null
                            && !status.matches(
                                    scope == StaffScope.DRIVERS ? "ACTIVE|STOPPING|STOPPED" : "ACTIVE|STOPPED"))
                    || (name != null && (name.isBlank() || !name.matches("[^\\p{Cntrl}]{1,30}")))
                    || (loginId != null && (loginId.isBlank() || !loginId.matches("[^\\p{Cntrl}]{1,40}")))
                    || (roleCode != null && !roleCode.matches("CENTRAL_GENERAL|TENANT_MASTER|BILLING_OPERATOR"))
                    || (after != null
                            && (after.issuedAt() == null
                                    || after.issuedAt().isBefore(Instant.EPOCH)
                                    || after.issuedAt().isAfter(Instant.parse("9999-12-31T23:59:59Z"))))) {
                throw ACC_INVALID_REQUEST.failure();
            }
            if (tenantId != null) StaffScope.tenantId(tenantId);
        }

        @Override
        public String toString() {
            return "Search[redacted]";
        }
    }

    @Transactional
    public PageSlice<StaffRow, Key> execute(StaffActor actor, StaffScope scope, Search search) {
        scope.verify(access, actor);
        search.validate(scope);
        List<String> roles = scope.targets(actor);
        StringBuilder sql = new StringBuilder(StaffRow.SELECT + StaffRow.FROM)
                .append(" WHERE a.role_code IN (")
                .append(String.join(",", Collections.nCopies(roles.size(), "?")))
                .append(")");
        var params = new ArrayList<Object>(roles);
        String tenant = scope == StaffScope.CENTRAL ? search.tenantId() : actor.tenantId();
        if (tenant != null) {
            sql.append(" AND a.tenant_id=?");
            params.add(tenant);
        }
        if (search.roleCode() != null) {
            sql.append(" AND a.role_code=?");
            params.add(search.roleCode());
        }
        if (search.status() != null) {
            sql.append(" AND a.status=?");
            params.add(search.status());
        }
        if (search.loginId() != null) {
            sql.append(" AND starts_with(a.login_id,?)");
            params.add(search.loginId());
        }
        Key after = search.after();
        if (after != null) {
            sql.append(" AND (a.created_at,a.account_id)<(?,?)");
            params.add(Timestamp.from(after.issuedAt()));
            params.add(StaffContacts.requestId(after.accountId()));
        }
        sql.append(" ORDER BY a.created_at DESC, a.account_id DESC");
        if (search.name() == null) {
            sql.append(" LIMIT ?");
            params.add(search.size() + 1);
        }
        // 이름은 암호화돼 있다. 허용된 행을 조금씩 읽고 이름까지 일치한 다음 행을 찾아야 커서가 정확하다.
        var rows = Objects.requireNonNull(jdbc.query(
                connection -> {
                    var statement = connection.prepareStatement(sql.toString());
                    statement.setFetchSize(100);
                    for (int i = 0; i < params.size(); i++) statement.setObject(i + 1, params.get(i));
                    return statement;
                },
                rs -> {
                    var matches = new ArrayList<StaffRow>();
                    while (matches.size() <= search.size() && rs.next()) {
                        String name = StaffRow.name(rs, data);
                        if (search.name() == null || name.contains(search.name()))
                            matches.add(StaffRow.read(rs, data, name, false));
                    }
                    return matches;
                }));
        events.lookup(actor, null, tenant);
        return PageSlice.of(rows, search.size(), row -> new Key(row.issuedAt().toInstant(), row.accountId()));
    }
}
