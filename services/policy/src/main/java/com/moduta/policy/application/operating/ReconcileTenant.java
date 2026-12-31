package com.moduta.policy.application.operating;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.policy.application.operating.ApplyTenantStatus.Change;
import com.moduta.policy.application.operating.ApplyTenantStatus.Mode;
import com.moduta.policy.infra.client.TenantClient;
import com.moduta.policy.infra.client.TenantStatusCache;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

/** F-POL-16 지자체 변경 반영과 정기 대조. 원본 조회를 마친 뒤에만 지자체 잠금을 잡는다. */
@Service
@RequiredArgsConstructor
public class ReconcileTenant {
    private final JdbcClient jdbc;
    private final TenantClient tenant;
    private final ApplyTenantStatus apply;
    private final TenantStatusCache cache;

    public enum Trigger {
        PUBLIC,
        EVENT,
        CLOSURE,
        DAILY
    }

    private record Snapshot(boolean ended, boolean done, boolean pending, boolean due, long applied, long latest) {}

    private Snapshot snapshot(String id) {
        return jdbc.sql("""
                SELECT ended_at IS NOT NULL, reconciled_at IS NOT NULL, is_end_pending,
                       scheduled_end_at<=statement_timestamp(), applied_no, latest_no
                FROM tenant_snapshot WHERE tenant_id=?
                """)
                .param(id)
                .query((r, n) -> new Snapshot(
                        r.getBoolean(1), r.getBoolean(2), r.getBoolean(3), r.getBoolean(4), r.getLong(5), r.getLong(6)))
                .optional()
                .orElse(new Snapshot(false, false, false, false, 0, 0));
    }

    public TenantStatus execute(String id, Trigger trigger) {
        try {
            var local = snapshot(id);
            if (local.ended()) {
                if (!local.done()) apply.execute(new Change(id, 0, 0, null, null, null), Mode.RECONCILE);
                return TenantStatus.ENDED;
            }
            if (trigger == Trigger.PUBLIC && !local.pending() && !local.due()) {
                var cached = cache.read(id);
                if (cached.isPresent() && cached.get() != TenantStatus.ENDED) return cached.get();
            }
            var response = tenant.status(id);
            var source = response == null ? null : response.data();
            if (source == null || !id.equals(source.tenantId()) || source.operationStatus() == null)
                throw POL_TENANT_STATUS_UNAVAILABLE.failure();
            TenantStatus status = TenantStatus.valueOf(source.operationStatus());
            if (source.flags() == null || !TenantStatusCache.consistent(status, source.flags(), source.ending()))
                throw POL_TENANT_STATUS_UNAVAILABLE.failure();
            boolean ended = status == TenantStatus.ENDED;
            if (!ended && (source.endedAt() != null || local.pending())) throw POL_TENANT_STATUS_UNAVAILABLE.failure();
            long latest = number(source.latestChangeNo());
            long applied = number(source.appliedNo());
            if (ended
                    && (applied == 0
                            || latest < applied
                            || source.endedAt() == null
                            || source.appliedAt() == null
                            || source.reservation() != null)) {
                apply.execute(new Change(id, 0, 0, TenantStatus.ENDED, null, null), Mode.KEEP_END);
                throw POL_TENANT_STATUS_UNAVAILABLE.failure();
            }
            if (applied == 0
                    || applied < local.applied()
                    || latest < applied
                    || source.appliedAt() == null
                    || (local.due() && latest < local.latest())) throw POL_TENANT_STATUS_UNAVAILABLE.failure();
            Instant schedule = null;
            var reservation = source.reservation();
            if (reservation != null) {
                long no = number(reservation.reservationNo());
                if (ended || no == 0 || no > latest || reservation.effectiveAt() == null)
                    throw POL_TENANT_STATUS_UNAVAILABLE.failure();
                if ("ENDED".equals(reservation.targetStatus())) schedule = reservation.effectiveAt();
                else if (!"PAUSED".equals(reservation.targetStatus())) throw POL_TENANT_STATUS_UNAVAILABLE.failure();
            }
            var change = new Change(id, latest, applied, status, schedule, source.endedAt());
            boolean recover = trigger == Trigger.DAILY && !ended;
            if (recover && (source.checkedAt() == null || source.appliedAt().isAfter(source.checkedAt())))
                throw POL_TENANT_STATUS_UNAVAILABLE.failure();
            try {
                apply.execute(change, recover ? Mode.DAILY : Mode.RECONCILE);
            } catch (RuntimeException failure) {
                if (ended) apply.execute(change, Mode.KEEP_END);
                throw failure;
            }
            if (ended && !snapshot(id).done()) throw POL_TENANT_STATUS_UNAVAILABLE.failure();
            return status;
        } catch (RemoteCallException e) {
            if (e.hasCode("TNT_TENANT_NOT_FOUND")) throw POL_DOCUMENT_NOT_PUBLIC.failure();
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        } catch (IllegalArgumentException | RestClientException | DataAccessException e) {
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        }
    }

    private static long number(@Nullable Long value) {
        return value != null && value > 0 && value <= 9007199254740991L ? value : 0;
    }
}
