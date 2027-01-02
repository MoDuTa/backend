package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.infra.client.TenantStatusClient;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/** F-ACC-11~16 관리자·배송기사 계정 관리. Gateway 통과 뒤 달라진 세션과 관할을 원본에서 확인한다. */
@Component
@RequiredArgsConstructor
public class StaffAccess {
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final TenantStatusClient tenant;

    public StaffActor require(StaffActor actor, String... allowedRoles) {
        requireSession(actor, allowedRoles);
        return actor;
    }

    Instant requireSession(StaffActor actor, String... allowedRoles) {
        if (!Arrays.asList(allowedRoles).contains(actor.role())) throw ACC_REQUESTER_INVALID.failure();
        return currentExpiry(actor).orElseThrow(ACC_REQUESTER_INVALID::failure);
    }

    boolean isCurrent(StaffActor actor) {
        return currentExpiry(actor).isPresent();
    }

    private Optional<Instant> currentExpiry(StaffActor actor) {
        String area = actor.tenantId();
        if (area != null
                && !jdbc.sql("""
                SELECT ended_at IS NULL AND (is_ready_confirmed OR ? <> 'TENANT_MASTER')
                FROM tenant_followup WHERE tenant_id=? FOR SHARE
                """)
                        .params(actor.role(), area)
                        .query(Boolean.class)
                        .optional()
                        .orElse(false)) return Optional.empty();
        return jdbc.sql("""
                SELECT s.absolute_expires_at FROM account a
                  JOIN login_session s ON s.account_id=a.account_id AND s.session_version=a.session_version
                WHERE a.account_id=? AND a.role_code=? AND a.tenant_id IS NOT DISTINCT FROM ?
                  AND a.status='ACTIVE' AND NOT a.is_change_required
                  AND s.session_id=? AND s.session_version=?
                FOR SHARE OF a
                """)
                .params(actor.id(), actor.role())
                .param(area)
                .params(actor.sessionId(), actor.sessionVersion())
                .query(Timestamp.class)
                .optional()
                .map(Timestamp::toInstant)
                .filter(expiry -> time.now().isBefore(expiry));
    }

    // R-ACC-02. 예정의 여부와 신청 시각은 이 판정에 쓰지 않는다.
    public void manage(String tenantId) {
        TenantStatusClient.Status status;
        try {
            var response = tenant.status(tenantId);
            if (response == null || response.data() == null) throw ACC_TENANT_CHECK_UNAVAILABLE.failure();
            status = response.data();
        } catch (RemoteCallException e) {
            if (Integer.valueOf(404).equals(e.getStatus()) && e.hasCode("TNT_TENANT_NOT_FOUND"))
                throw ACC_TENANT_NOT_MANAGEABLE.failure();
            throw ACC_TENANT_CHECK_UNAVAILABLE.failure();
        } catch (RestClientException e) {
            throw ACC_TENANT_CHECK_UNAVAILABLE.failure();
        }
        if (!tenantId.equals(status.tenantId()) || status.operationStatus() == null || status.flags() == null)
            throw ACC_TENANT_CHECK_UNAVAILABLE.failure();
        boolean expected = switch (status.operationStatus()) {
            case "READY", "ACTIVE", "PAUSED" -> true;
            case "REGISTERED", "ENDED" -> false;
            default -> throw ACC_TENANT_CHECK_UNAVAILABLE.failure();
        };
        if (!Boolean.valueOf(expected).equals(status.flags().isAccountManageAllowed()))
            throw ACC_TENANT_CHECK_UNAVAILABLE.failure();
        if (!expected) throw ACC_TENANT_NOT_MANAGEABLE.failure();
    }
}
