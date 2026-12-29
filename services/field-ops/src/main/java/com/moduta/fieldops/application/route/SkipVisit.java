package com.moduta.fieldops.application.route;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_SCAN_PENDING;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_SESSION_NOT_ACTIVE;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_VISIT_NOT_FOUND;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_VISIT_NOT_PLANNED;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.route.dto.RouteResult.Skipped;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-06 방문지 건너뛰기와 30분 재할당 제외 기록(API-FOP-24). */
@Service
@RequiredArgsConstructor
public class SkipVisit {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final long COOLDOWN_MINUTES = 30L;

    private final JdbcClient jdbc;
    private final DatabaseTime dbTime;

    private record DriverSessionRow(@Nullable String activeSessionId) {}

    private record VisitRow(
            String visitId,
            String centerId,
            String placeType,
            @Nullable String stationId,
            String status,
            @Nullable OffsetDateTime closedAt) {}

    @Transactional
    public Skipped execute(String driverId, String visitId, @Nullable String reason) {
        if (visitId.isBlank() || visitId.length() > 40 || reason == null) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        String trimmedReason = reason.trim();
        if (trimmedReason.isEmpty() || trimmedReason.length() > 200) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }

        // 전역 잠금 순서: driver -> visit
        var driver = jdbc.sql("""
                select active_session_id
                  from driver
                 where driver_id = ?
                   for update
                """)
                .param(driverId)
                .query(DriverSessionRow.class)
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_SESSION_NOT_ACTIVE));

        if (driver.activeSessionId() == null) {
            throw new BusinessException(FOP_SESSION_NOT_ACTIVE);
        }

        var visit = jdbc.sql("""
                select visit_id, center_id, place_type, station_id, status, closed_at
                  from visit
                 where visit_id = :visitId and driver_id = :driverId
                   for update
                """)
                .param("visitId", visitId)
                .param("driverId", driverId)
                .query((rs, idx) -> {
                    OffsetDateTime closed = rs.getObject("closed_at", OffsetDateTime.class);
                    return new VisitRow(
                            rs.getString("visit_id"),
                            rs.getString("center_id"),
                            rs.getString("place_type"),
                            rs.getString("station_id"),
                            rs.getString("status"),
                            closed == null ? null : closed.withOffsetSameInstant(KST));
                })
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_VISIT_NOT_FOUND));

        if ("SKIPPED".equals(visit.status())) {
            OffsetDateTime expiresAt = findCooldownExpiry(driverId, visit.stationId(), visit.closedAt());
            return new Skipped(visit.visitId(), "SKIPPED", expiresAt);
        }

        if (!"PLANNED".equals(visit.status()) || !"STATION".equals(visit.placeType()) || visit.stationId() == null) {
            throw new BusinessException(FOP_VISIT_NOT_PLANNED);
        }

        OffsetDateTime now = dbTime.now().atOffset(KST);
        // D-FOP-35: 잠금 후 별도 문장으로 처리 중 스캔 유무를 확인하며 건너뜀 전환한다.
        int updated = jdbc.sql("""
                update visit
                   set status = 'SKIPPED',
                       closed_at = :now,
                       close_reason = 'DRIVER_SKIP',
                       skip_note = :reason
                 where visit_id = :visitId
                   and driver_id = :driverId
                   and status = 'PLANNED'
                   and not exists (
                       select 1 from scan s where s.visit_id = visit.visit_id and s.status = 'PROCESSING'
                   )
                   and not exists (
                       select 1 from not_found_report nf where nf.visit_id = visit.visit_id and nf.status = 'PROCESSING'
                   )
                """)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("reason", trimmedReason)
                .param("visitId", visitId)
                .param("driverId", driverId)
                .update();
        if (updated != 1) {
            throw new BusinessException(FOP_SCAN_PENDING);
        }

        // 연결된 미완료 작업을 미배정으로 풀어 F-FOP-09가 다른 업무 중 기사에게 재배정하게 한다.
        jdbc.sql("""
                update visit_task
                   set visit_id = null,
                       assign_seq = assign_seq + 1,
                       unassigned_reason = 'COOLDOWN'
                 where visit_id = :visitId
                   and status = 'OPEN'
                """).param("visitId", visitId).update();

        OffsetDateTime expiresAt = now.plusMinutes(COOLDOWN_MINUTES);
        jdbc.sql("""
                insert into skip_cooldown(driver_id, station_id, visit_id, expires_at)
                values (:driverId, :stationId, :visitId, :expiresAt)
                on conflict (driver_id, station_id) do update
                   set visit_id = excluded.visit_id,
                       expires_at = greatest(skip_cooldown.expires_at, excluded.expires_at)
                """)
                .param("driverId", driverId)
                .param("stationId", visit.stationId())
                .param("visitId", visitId)
                .param("expiresAt", expiresAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        jdbc.sql("""
                insert into center_state(center_id, recalc_requested_seq)
                values (:centerId, 1)
                on conflict (center_id) do update
                   set recalc_requested_seq = center_state.recalc_requested_seq + 1
                """).param("centerId", visit.centerId()).update();

        return new Skipped(visitId, "SKIPPED", expiresAt);
    }

    private OffsetDateTime findCooldownExpiry(
            String driverId, @Nullable String stationId, @Nullable OffsetDateTime closedAt) {
        if (stationId != null) {
            OffsetDateTime stored = jdbc.sql("""
                    select expires_at
                      from skip_cooldown
                     where driver_id = :driverId and station_id = :stationId
                    """)
                    .param("driverId", driverId)
                    .param("stationId", stationId)
                    .query((rs, idx) ->
                            rs.getObject("expires_at", OffsetDateTime.class).withOffsetSameInstant(KST))
                    .optional()
                    .orElse(null);
            if (stored != null) {
                return stored;
            }
        }
        OffsetDateTime base = closedAt != null ? closedAt : dbTime.now().atOffset(KST);
        return base.plusMinutes(COOLDOWN_MINUTES);
    }
}
