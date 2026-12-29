package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.persistence.DatabaseTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-21 지자체 이용자 최소 정보 제공. 거절된 요청도 목록과 확인값을 제외하고 감사한다. */
@Service
@RequiredArgsConstructor
public class LookupUsers {
    private final StaffAccess access;
    private final BillingVerification proof;
    private final StaffEvents events;
    private final PersonalData data;
    private final DatabaseTime time;
    private final TransactionTemplate tx;
    private final JdbcClient jdbc;

    public record User(String userId, @Nullable String maskedName, String status) {
        @Override
        public String toString() {
            return "User[redacted]";
        }
    }

    public record Result(List<User> users) {}

    private record Outcome(
            @Nullable Result result, @Nullable AccountError error) {}

    public Result execute(StaffActor actor, String token, List<String> ids) {
        var result = tx.execute(status -> {
            String tenant = actor.tenantId();
            boolean allowed =
                    tenant != null && Set.of("TENANT_MASTER", "TENANT_GENERAL").contains(actor.role());
            if (allowed && !access.isCurrent(actor)) {
                events.userLookup(actor, false, time.now());
                return new Outcome(null, ACC_REQUESTER_INVALID);
            }
            var now = time.now();
            if (!allowed
                    || ids.isEmpty()
                    || ids.size() > 100
                    || !proof.permits(token, Objects.requireNonNull(tenant), ids, now)) {
                events.userLookup(actor, false, now);
                return new Outcome(null, ids.size() > 100 ? ACC_LOOKUP_LIMIT_EXCEEDED : ACC_USER_LOOKUP_DENIED);
            }
            var users = jdbc.sql("""
            SELECT a.account_id,a.status,p.name_cipher FROM account a LEFT JOIN citizen_profile p USING(account_id)
            WHERE a.role_code='CITIZEN' AND a.account_id IN (:ids)
            """)
                    .param("ids", ids)
                    .query((r, n) -> {
                        String id = r.getString(1), state = r.getString(2);
                        byte[] cipher = r.getBytes(3);
                        String masked = null;
                        if (cipher != null
                                && !Set.of("FIRST_LOGIN", "WITHDRAWN").contains(state)) {
                            var name = data.open("citizen_profile", id, "name_cipher", cipher);
                            masked = name.substring(0, name.offsetByCodePoints(0, 1)) + "**";
                        }
                        return new User(id, masked, state);
                    })
                    .list();
            if (users.size() != new HashSet<>(ids).size()) {
                events.userLookup(actor, false, now);
                return new Outcome(null, ACC_USER_LOOKUP_DENIED);
            }
            events.userLookup(actor, true, now);
            return new Outcome(new Result(users), null);
        });
        // 거절 감사가 커밋된 뒤에만 오류로 응답한다.
        var error = Objects.requireNonNull(result).error();
        if (error != null) throw error.failure();
        return Objects.requireNonNull(result.result());
    }
}
