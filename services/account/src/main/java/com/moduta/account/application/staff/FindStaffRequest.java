package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.common.core.error.BusinessException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-11·14 발급 결과 확인, F-ACC-13·16 교체·재발급 결과 확인(S4·S6). */
@Service
@RequiredArgsConstructor
public class FindStaffRequest {
    private final StaffAccess access;
    private final StaffContacts contacts;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public record Result(
            String result,
            @Nullable String accountId,
            @Nullable String loginId,
            @Nullable String name) {
        @Override
        public String toString() {
            return "StaffRequest[" + result + "]";
        }
    }

    private record Row(
            String action,
            String status,
            String id,
            String login,
            String role,
            @Nullable String tenantId) {}

    public Result execute(StaffActor actor, String manager, String requestId, String action, @Nullable String target) {
        String key = StaffContacts.requestId(requestId);
        boolean local = "TENANT_MASTER".equals(manager), ops = "ROOT".equals(manager);
        boolean issue = "ISSUE_ADMIN".equals(action) || (local && "ISSUE_DRIVER".equals(action));
        if (!issue && !"REPLACE".equals(action) && !"REISSUE".equals(action)) throw ACC_INVALID_REQUEST.failure();
        if ((issue && target != null)
                || (!issue && !ops && target == null)
                || (target != null && target.length() != 36)) throw ACC_INVALID_REQUEST.failure();
        String targetId = target == null ? null : StaffContacts.requestId(target);
        try {
            return Objects.requireNonNull(tx.execute(ignored -> {
                access.require(actor, manager);
                if (issue) {
                    // 발급 트랜잭션이 확정되기 전에 미접수로 잘못 안내하지 않는다.
                    String function = "ISSUE_DRIVER".equals(action) ? "F-ACC-14" : "F-ACC-11";
                    jdbc.sql("SELECT pg_advisory_xact_lock_shared(2114,hashtext(?))")
                            .param(function + ":" + Objects.toString(actor.tenantId(), "000"))
                            .query()
                            .singleRow();
                } else {
                    // 공개할 수 있는 진행 상태는 원래 요청자·번호·대상·종류가 모두 같은 변경뿐이다.
                    String operation = operationKey(actor.id(), key, action, targetId);
                    if (!jdbc.sql("SELECT pg_try_advisory_xact_lock_shared(2123,hashtext(?))")
                            .param(operation)
                            .query(Boolean.class)
                            .single()) return new Result("PROCESSING", null, null, null);
                    if (!jdbc.sql("SELECT pg_try_advisory_xact_lock_shared(2113,hashtext(?))")
                            .param(actor.id() + ":" + key)
                            .query(Boolean.class)
                            .single()) throw ACC_REQUEST_CONFLICT.failure();
                }
                return find(actor, key, action, targetId, issue, local, ops);
            }));
        } catch (DataAccessException | TransactionException e) {
            throw ACC_RESULT_UNCONFIRMED.failure();
        } catch (BusinessException e) {
            if (e.getErrorCode() == ACC_TEMPORARY_UNAVAILABLE || e.getErrorCode() == ACC_ACCOUNT_NOT_FOUND)
                throw ACC_RESULT_UNCONFIRMED.failure();
            throw e;
        }
    }

    static String operationKey(String actor, String key, String action, @Nullable String target) {
        return actor + ":" + key + ":" + action + ":" + Objects.toString(target, "central_master");
    }

    private Result find(
            StaffActor actor,
            String key,
            String action,
            @Nullable String target,
            boolean issue,
            boolean local,
            boolean ops) {
        // 요청 키는 기능마다 독립이다. 지자체 MASTER가 관리자와 기사에 같은 번호를 썼을 수도 있다.
        var rows = jdbc.sql("""
            SELECT r.action,r.status,r.target_id,a.login_id,a.role_code,a.tenant_id
            FROM staff_request r LEFT JOIN account a ON a.account_id=r.target_id AND a.tenant_id IS NOT DISTINCT FROM r.tenant_id
            WHERE r.actor_id=? AND r.request_id=? AND r.function_code IN ('F-ACC-11','F-ACC-13','F-ACC-14','F-ACC-16')
              AND (r.tenant_id IS NOT DISTINCT FROM ? OR (? AND a.role_code='TENANT_MASTER'))
            """)
                .params(actor.id(), key)
                .param(actor.tenantId())
                .param("CENTRAL_MASTER".equals(actor.role()))
                .query((r, n) -> new Row(
                        r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getString(6)))
                .list();
        for (var row : rows) {
            if (!action.equals(row.action())) continue;
            if (!issue && (target == null ? !"CENTRAL_MASTER".equals(row.role()) : !target.equals(row.id()))) continue;
            if (row.role() == null) throw ACC_RESULT_UNCONFIRMED.failure();
            boolean visible = local
                    ? Set.of("TENANT_GENERAL", "DRIVER").contains(row.role())
                    : ops
                            ? ("ACCOUNT_OPERATOR".equals(row.role())
                                    || (!issue && target == null && "CENTRAL_MASTER".equals(row.role())))
                            : Set.of("CENTRAL_GENERAL", "BILLING_OPERATOR", "TENANT_MASTER")
                                    .contains(row.role());
            if (!visible) throw ACC_REQUEST_CONFLICT.failure();
            if ("PENDING".equals(row.status())) return new Result("PROCESSING", null, null, null);
            if (!"DONE".equals(row.status())) throw ACC_RESULT_UNCONFIRMED.failure();
            return new Result(
                    "DONE",
                    row.id(),
                    row.login(),
                    contacts.current(row.id(), row.tenantId()).name());
        }
        if (!rows.isEmpty()) throw ACC_REQUEST_CONFLICT.failure();
        return new Result("NOT_RECEIVED", null, null, null);
    }
}
