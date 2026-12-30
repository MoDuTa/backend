package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.PersonalData;
import com.moduta.account.domain.SessionState;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-17 배송기사 계정 사용 중지. 제출마다 처음 입력을 보존하고 중지 요청은 기사별로 한 번만 만든다. */
@Service
@RequiredArgsConstructor
public class StopDriver {
    private final StaffAccess access;
    private final StaffEvents events;
    private final DriverStopSessions sessions;
    private final DriverStopCheck check;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final DatabaseTime time;
    private final BusinessNumbers numbers;
    private final PersonalData data;

    public record Command(String driverId, String submissionId, String reason) {
        public Command {
            driverId = StaffContacts.requestId(driverId);
            submissionId = StaffContacts.requestId(submissionId);
            if (reason == null
                    || !reason.strip().matches("[^\\p{Cntrl}]{5,200}")
                    || reason.codePointCount(0, reason.length()) > 200) throw ACC_INVALID_REQUEST.failure();
        }

        String digest(PersonalData data, long version) {
            return data.digest("identity", version, "DRIVER_STOP", submissionId, driverId, reason);
        }

        @Override
        public String toString() {
            return "Command[redacted]";
        }
    }

    public record Result(
            String stopRequestId,
            String status,
            @Nullable String stopReason,
            @Nullable String rejectReason,
            @Nullable Integer loadCount) {}

    private record Receipt(String id, @Nullable SessionState accepted) {}

    public Result execute(StaffActor actor, Command input) {
        String tenant = actor.tenantId();
        if (tenant == null || !"TENANT_MASTER".equals(actor.role())) throw ACC_REQUESTER_INVALID.failure();
        authorize(actor, tenant);
        // 처음 확인한 진행 건이 계정 잠금을 기다리는 사이 끝나도 같은 제출을 새 중지로 실행하지 않는다.
        var observed = pending(tenant, input.driverId());
        for (int retry = 0; retry < 3; retry++) {
            var before = sessions.driver(tenant, input.driverId(), false);
            boolean prepare = observed.isEmpty()
                    && "ACTIVE".equals(before.status())
                    && previous(actor, tenant, input).isEmpty();
            if (prepare && !sessions.prepare(before)) continue;
            var accepted = tx.execute(transaction -> {
                authorize(actor, tenant);
                var locked = sessions.driver(tenant, input.driverId(), true);
                var previous = previous(actor, tenant, input);
                if (previous.isPresent()) return Optional.of(new Receipt(previous.get(), null));
                var pending = observed.or(() -> pending(tenant, input.driverId()));
                String stopId = pending.orElseGet(numbers::next);
                if (pending.isEmpty()) {
                    if ("TERMINATED".equals(locked.stopReason())) throw ACC_ACCOUNT_TERMINATED.failure();
                    if (!"ACTIVE".equals(locked.status())) throw ACC_STATE_NOT_ALLOWED.failure();
                    if (!prepare || locked.recordNo() != before.recordNo()) return Optional.<Receipt>empty();
                    accept(actor, tenant, input, stopId, locked);
                }
                // 다른 기사를 대상으로 같은 제출이 먼저 커밋됐으면 새 요청까지 롤백하고 원래 입력을 대조한다.
                if (jdbc.sql("""
                    INSERT INTO driver_stop_submission(actor_id,tenant_id,submission_id,driver_id,stop_id,input_hash)
                    VALUES (?,?,?,?,?,?) ON CONFLICT DO NOTHING
                    """)
                                .params(
                                        actor.id(),
                                        tenant,
                                        input.submissionId(),
                                        input.driverId(),
                                        stopId,
                                        input.digest(data, data.version("identity")))
                                .update()
                        == 0) {
                    transaction.setRollbackOnly();
                    return Optional.<Receipt>empty();
                }
                return Optional.of(new Receipt(stopId, pending.isEmpty() ? locked : null));
            });
            if (Objects.requireNonNull(accepted).isEmpty()) continue;
            var receipt = accepted.get();
            if (receipt.accepted() != null) {
                sessions.publish(receipt.accepted(), time.now());
                check.execute(new DriverStopCheck.Attempt(tenant, input.driverId(), receipt.id(), null, 0));
            }
            return result(tenant, input.driverId(), receipt.id());
        }
        throw ACC_SESSION_SYNC_FAILED.failure();
    }

    private Optional<String> pending(String tenant, String driver) {
        return jdbc.sql("""
            SELECT stop_id FROM driver_stop_request WHERE tenant_id=? AND driver_id=? AND status='PENDING'
            """).params(tenant, driver).query(String.class).optional();
    }

    private void authorize(StaffActor actor, String tenant) {
        if (jdbc.sql("SELECT ended_at IS NOT NULL FROM tenant_followup WHERE tenant_id=? FOR SHARE")
                .param(tenant)
                .query(Boolean.class)
                .optional()
                .orElse(false)) throw ACC_ACCOUNT_TERMINATED.failure();
        access.require(actor, "TENANT_MASTER");
    }

    private Optional<String> previous(StaffActor actor, String tenant, Command input) {
        return jdbc.sql("""
            SELECT stop_id,driver_id,input_hash FROM driver_stop_submission
            WHERE actor_id=? AND tenant_id=? AND submission_id=?
            """)
                .params(actor.id(), tenant, input.submissionId())
                .query((r, n) -> {
                    String hash = r.getString("input_hash");
                    if (!input.driverId().equals(r.getString("driver_id"))
                            || data.identityKeyVersions().stream().noneMatch(v -> hash.equals(input.digest(data, v))))
                        throw ACC_REQUEST_CONFLICT.failure();
                    return r.getString("stop_id");
                })
                .optional();
    }

    private void accept(StaffActor actor, String tenant, Command input, String stopId, SessionState locked) {
        var now = time.now();
        sessions.change(locked, "STOPPING", now);
        jdbc.sql("""
            INSERT INTO driver_stop_request(stop_id,tenant_id,driver_id,actor_id,status,reason,first_deadline,next_check_at,created_at)
            VALUES (?,?,?,?,'PENDING',?,?,?,?)
            """)
                .params(
                        stopId,
                        tenant,
                        input.driverId(),
                        actor.id(),
                        input.reason(),
                        Timestamp.from(now.plus(DriverStopCheck.RESPONSE_WAIT)),
                        Timestamp.from(now.plus(DriverStopCheck.CLAIM_DURATION)),
                        Timestamp.from(now))
                .update();
        events.driver(input.driverId(), tenant, now);
    }

    private Result result(String tenant, String driver, String id) {
        return Objects.requireNonNull(tx.execute(transaction -> {
            var result = jdbc.sql("""
                SELECT status,confirmed_reason,result_reason,load_count FROM driver_stop_request
                WHERE tenant_id=? AND driver_id=? AND stop_id=? FOR UPDATE
                """)
                    .params(tenant, driver, id)
                    .query((r, n) -> new Result(
                            id,
                            r.getString(1),
                            "CONFIRMED".equals(r.getString(1))
                                    ? Objects.requireNonNullElse(r.getString(2), "ADMIN")
                                    : null,
                            r.getString(3),
                            r.getObject(4, Integer.class)))
                    .single();
            if ("PENDING".equals(result.status()))
                jdbc.sql("""
                UPDATE driver_stop_request SET pending_response_at=clock_timestamp()
                WHERE tenant_id=? AND driver_id=? AND stop_id=? AND pending_response_at IS NULL
                """).params(tenant, driver, id).update();
            return result;
        }));
    }
}
