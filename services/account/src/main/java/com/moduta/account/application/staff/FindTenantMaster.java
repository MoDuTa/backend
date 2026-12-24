package com.moduta.account.application.staff;

import com.moduta.account.domain.PersonalData;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-12 관리자 계정 조회. 지자체 상세에는 현재 MASTER의 표시 정보만 제공한다. */
@Service
@RequiredArgsConstructor
public class FindTenantMaster {
    private final StaffAccess access;
    private final StaffEvents events;
    private final JdbcClient jdbc;
    private final PersonalData data;

    public record Result(
            String tenantId,
            boolean isIssued,
            @Nullable String accountId,
            @Nullable String loginId,
            @Nullable String name) {
        @Override
        public String toString() {
            return "TenantMaster[redacted]";
        }
    }

    @Transactional
    public Result execute(StaffActor actor, String tenantId) {
        StaffScope.CENTRAL.verify(access, actor);
        StaffScope.tenantId(tenantId);
        var result = jdbc.sql("SELECT a.account_id, a.login_id, c.contact_id, c.name_cipher " + StaffRow.FROM
                        + " WHERE a.tenant_id=? AND a.role_code='TENANT_MASTER'")
                .param(tenantId)
                .query((r, n) -> new Result(
                        tenantId, true, r.getString("account_id"), r.getString("login_id"), StaffRow.name(r, data)))
                .optional()
                .orElseGet(() -> new Result(tenantId, false, null, null, null));
        events.lookup(actor, result.accountId(), tenantId);
        return result;
    }
}
