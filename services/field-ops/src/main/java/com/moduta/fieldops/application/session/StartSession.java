package com.moduta.fieldops.application.session;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_BEFORE_DEPARTURE_TIME;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_CENTER_NOT_ASSIGNED;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_DEPARTURE_TIME_NOT_CONFIGURED;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_DRIVER_LOCKED;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_DRIVER_NOT_FOUND;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_TENANT_NOT_OPERATING;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.session.dto.SessionResult.Started;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-05 배송기사 업무 세션 시작과 기존 활성 세션 복원. */
@Service
@RequiredArgsConstructor
public class StartSession {
    private static final BigDecimal MIN_LAT = new BigDecimal("-90");
    private static final BigDecimal MAX_LAT = new BigDecimal("90");
    private static final BigDecimal MIN_LON = new BigDecimal("-180");
    private static final BigDecimal MAX_LON = new BigDecimal("180");
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final long DEPARTURE_WINDOW_MINUTES = 30;

    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final DatabaseTime dbTime;

    private record DriverState(
            String accountStatus,
            String lockStatus,
            @Nullable String centerId,
            @Nullable String activeSessionId,
            int normalLoad,
            int brokenLoad) {}

    private record SessionRow(
            String sessionId,
            String status,
            String centerId,
            OffsetDateTime startedAt,
            @Nullable OffsetDateTime scheduledDepartureAt) {}

    @Transactional
    public Started execute(String driverId, @Nullable BigDecimal latitude, @Nullable BigDecimal longitude) {
        validateCoordinates(latitude, longitude);

        var driver = jdbc.sql("""
                select account_status, lock_status, center_id, active_session_id, normal_load, broken_load
                  from driver
                 where driver_id = ?
                   for update
                """)
                .param(driverId)
                .query(DriverState.class)
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_DRIVER_NOT_FOUND));

        if (driver.activeSessionId() != null) {
            var existing = jdbc.sql("""
                    select session_id, status, center_id, started_at, scheduled_departure_at
                      from driver_session
                     where session_id = ?
                    """)
                    .param(driver.activeSessionId())
                    .query((rs, idx) -> new SessionRow(
                            rs.getString("session_id"),
                            rs.getString("status"),
                            rs.getString("center_id"),
                            rs.getObject("started_at", OffsetDateTime.class).withOffsetSameInstant(KST),
                            toKst(rs.getObject("scheduled_departure_at", OffsetDateTime.class))))
                    .single();
            return new Started(
                    existing.sessionId(),
                    existing.status(),
                    existing.centerId(),
                    existing.startedAt(),
                    existing.scheduledDepartureAt(),
                    driver.normalLoad(),
                    driver.brokenLoad(),
                    true);
        }

        String tenantStatus = jdbc.sql("select current_status from tenant_snapshot where singleton_id = 1")
                .query(String.class)
                .optional()
                .orElse(null);
        if (!"READY".equals(tenantStatus) && !"ACTIVE".equals(tenantStatus)) {
            throw new BusinessException(FOP_TENANT_NOT_OPERATING);
        }
        if (!"NORMAL".equals(driver.lockStatus()) || !"ACTIVE".equals(driver.accountStatus())) {
            throw new BusinessException(FOP_DRIVER_LOCKED);
        }
        String centerId = driver.centerId();
        if (centerId == null) {
            throw new BusinessException(FOP_CENTER_NOT_ASSIGNED);
        }

        List<LocalTime> configuredTimes = jdbc.sql("""
                select departure_time
                  from relocation_departure_time
                 order by departure_time asc
                """)
                .query((rs, idx) -> rs.getObject("departure_time", LocalTime.class))
                .list();
        if (configuredTimes.isEmpty()) {
            throw new BusinessException(FOP_DEPARTURE_TIME_NOT_CONFIGURED);
        }

        OffsetDateTime startedAt = dbTime.now().atOffset(KST);
        LocalDate todayKst = startedAt.toLocalDate();
        OffsetDateTime earliestDeparture = OffsetDateTime.of(todayKst, configuredTimes.getFirst(), KST);
        if (startedAt.isBefore(earliestDeparture.minusMinutes(DEPARTURE_WINDOW_MINUTES))) {
            throw new BusinessException(FOP_BEFORE_DEPARTURE_TIME);
        }
        OffsetDateTime scheduledDepartureAt = configuredTimes.stream()
                .map(time -> OffsetDateTime.of(todayKst, time, KST))
                .filter(departure -> !startedAt.isBefore(departure.minusMinutes(DEPARTURE_WINDOW_MINUTES))
                        && !startedAt.isAfter(departure))
                .findFirst()
                .orElse(null);

        String sessionId = numbers.next();

        int updated;
        if (latitude != null && longitude != null) {
            updated = jdbc.sql("""
                    update driver
                       set active_session_id = :sessionId,
                           last_latitude = :lat,
                           last_longitude = :lon,
                           gps_updated_at = :now
                     where driver_id = :driverId
                       and active_session_id is null
                       and lock_status = 'NORMAL'
                       and account_status = 'ACTIVE'
                       and center_id is not null
                    """)
                    .param("sessionId", sessionId)
                    .param("lat", latitude)
                    .param("lon", longitude)
                    .param("now", startedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("driverId", driverId)
                    .update();
        } else {
            updated = jdbc.sql("""
                    update driver
                       set active_session_id = :sessionId
                     where driver_id = :driverId
                       and active_session_id is null
                       and lock_status = 'NORMAL'
                       and account_status = 'ACTIVE'
                       and center_id is not null
                    """)
                    .param("sessionId", sessionId)
                    .param("driverId", driverId)
                    .update();
        }
        if (updated != 1) {
            throw new BusinessException(FOP_DRIVER_LOCKED);
        }

        jdbc.sql("""
                insert into driver_session(session_id, driver_id, center_id, status, started_at, scheduled_departure_at)
                values (:sessionId, :driverId, :centerId, 'ACTIVE', :startedAt, :scheduledDepartureAt)
                """)
                .param("sessionId", sessionId)
                .param("driverId", driverId)
                .param("centerId", centerId)
                .param("startedAt", startedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("scheduledDepartureAt", scheduledDepartureAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        jdbc.sql("""
                insert into center_state(center_id, recalc_requested_seq)
                values (:centerId, 1)
                on conflict (center_id) do update
                   set recalc_requested_seq = center_state.recalc_requested_seq + 1
                """).param("centerId", centerId).update();

        return new Started(
                sessionId,
                "ACTIVE",
                centerId,
                startedAt,
                scheduledDepartureAt,
                driver.normalLoad(),
                driver.brokenLoad(),
                false);
    }

    private static @Nullable OffsetDateTime toKst(@Nullable OffsetDateTime value) {
        return value == null ? null : value.withOffsetSameInstant(KST);
    }

    private static void validateCoordinates(@Nullable BigDecimal latitude, @Nullable BigDecimal longitude) {
        if ((latitude == null) != (longitude == null)) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        if (latitude != null && longitude != null) {
            if (latitude.compareTo(MIN_LAT) < 0
                    || latitude.compareTo(MAX_LAT) > 0
                    || longitude.compareTo(MIN_LON) < 0
                    || longitude.compareTo(MAX_LON) > 0) {
                throw new BusinessException(FOP_INVALID_INPUT);
            }
        }
    }
}
