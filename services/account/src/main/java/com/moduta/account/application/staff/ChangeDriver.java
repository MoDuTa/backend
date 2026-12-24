package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-16 배송기사 정보 수정·재개·재발급 중 정보 수정과 재개. */
@Service
@RequiredArgsConstructor
public class ChangeDriver {
    private final StaffAccess access;
    private final StaffContacts contacts;
    private final StaffEvents events;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public sealed interface Command permits Edit, Resume {}

    public record Edit(@Nullable String name, @Nullable String phone) implements Command {
        public Edit {
            if (name == null && phone == null) throw ACC_INVALID_REQUEST.failure();
            if (name != null) name = StaffContacts.name(name);
            if (phone != null) phone = StaffContacts.phone(phone);
        }

        @Override
        public String toString() {
            return "Edit[redacted]";
        }
    }

    public record Resume(String stopRequestId) implements Command {
        public Resume {
            stopRequestId = StaffContacts.requestId(stopRequestId);
        }
    }

    public sealed interface Result permits Updated, Resumed {}

    public record Updated(String driverId, String name, String phone, String status, long accountVersion)
            implements Result {
        @Override
        public String toString() {
            return "Updated[redacted]";
        }
    }

    public record Resumed(String driverId, String status, String resumedStopRequestId, long accountVersion)
            implements Result {}

    private record Driver(String status, long version) {}

    public Result execute(StaffActor actor, String driverId, Command command) {
        String id = StaffContacts.requestId(driverId);
        var manager = access.require(actor, "TENANT_MASTER");
        var tenant = Objects.requireNonNull(manager.tenantId());
        target(id, tenant, command, false);
        access.manage(tenant);
        return Objects.requireNonNull(tx.execute(transaction -> {
            access.require(manager, "TENANT_MASTER");
            var driver = target(id, tenant, command, true);
            return switch (command) {
                case Edit edit -> update(manager, id, tenant, driver, edit);
                case Resume resume -> resume(manager, id, tenant, driver, resume.stopRequestId());
            };
        }));
    }

    private Driver target(String id, String tenant, Command command, boolean lock) {
        var driver = jdbc.sql("""
                SELECT status, stop_reason, state_version FROM account
                WHERE tenant_id=? AND account_id=? AND role_code='DRIVER'
                """ + (lock ? " FOR UPDATE" : ""))
                .params(tenant, id)
                .query((row, n) -> {
                    if ("TERMINATED".equals(row.getString("stop_reason"))) throw ACC_ACCOUNT_TERMINATED.failure();
                    return new Driver(row.getString("status"), row.getLong("state_version"));
                })
                .optional()
                .orElseThrow(ACC_ACCOUNT_NOT_FOUND::failure);
        if (driver.status().equals("STOPPING")) throw ACC_DRIVER_STOP_IN_PROGRESS.failure();
        if (command instanceof Resume resume) {
            if (!driver.status().equals("STOPPED")) throw ACC_STATE_NOT_ALLOWED.failure();
            if (!lock
                    && !jdbc.sql("""
                    SELECT EXISTS(SELECT 1 FROM driver_stop_request
                    WHERE tenant_id=? AND driver_id=? AND stop_id=? AND status='CONFIRMED' AND resumed_at IS NULL)
                    """)
                            .params(tenant, id, resume.stopRequestId())
                            .query(Boolean.class)
                            .single()) {
                throw ACC_STOP_REQUEST_MISMATCH.failure();
            }
        }
        return driver;
    }

    private Updated update(StaffActor manager, String id, String tenant, Driver driver, Edit edit) {
        // 계정 잠금 아래에서 최신 연락처에 제출한 항목만 덮어쓴다.
        var previous = contacts.current(id, tenant);
        String name = edit.name() == null ? previous.name() : edit.name();
        String phone = edit.phone() == null ? previous.phone() : edit.phone();
        if (phone == null) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        if (name.equals(previous.name()) && phone.equals(previous.phone())) {
            return new Updated(id, name, phone, driver.status(), driver.version());
        }
        var now = clock.instant();
        contacts.replace(id, "DRIVER", tenant, name, phone, now);
        long version = jdbc.sql("""
                UPDATE account SET state_version=state_version+1
                WHERE tenant_id=? AND account_id=? AND role_code='DRIVER'
                RETURNING state_version
                """).params(tenant, id).query(Long.class).single();
        events.changed(manager, id, "DRIVER", tenant, "DRIVER_UPDATED", now);
        return new Updated(id, name, phone, driver.status(), version);
    }

    private Resumed resume(StaffActor manager, String id, String tenant, Driver driver, String stopId) {
        var now = clock.instant();
        long version = driver.version() + 1;
        int released = jdbc.sql("""
                UPDATE driver_stop_request SET resumed_at=?, resume_version=?
                WHERE tenant_id=? AND driver_id=? AND stop_id=? AND status='CONFIRMED' AND resumed_at IS NULL
                """)
                .params(Timestamp.from(now), version, tenant, id, stopId)
                .update();
        if (released != 1) throw ACC_STOP_REQUEST_MISMATCH.failure();
        int changed = jdbc.sql("""
                UPDATE account SET status='ACTIVE', stop_reason=NULL, state_version=state_version+1
                WHERE tenant_id=? AND account_id=? AND role_code='DRIVER' AND status='STOPPED'
                AND stop_reason='ADMIN' AND state_version=?
                """).params(tenant, id, driver.version()).update();
        if (changed != 1) throw ACC_STATE_NOT_ALLOWED.failure();
        events.changed(manager, id, "DRIVER", tenant, "ACCOUNT_RESUMED", now);
        return new Resumed(id, "ACTIVE", stopId, version);
    }
}
