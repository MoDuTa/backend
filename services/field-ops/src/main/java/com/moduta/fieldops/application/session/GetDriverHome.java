package com.moduta.fieldops.application.session;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_DRIVER_NOT_FOUND;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.session.dto.SessionResult.*;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-05 배송기사 홈 조회와 활성 세션 복원. */
@Service
@RequiredArgsConstructor
public class GetDriverHome {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final DateTimeFormatter DEPARTURE_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    private final JdbcClient jdbc;
    private final DatabaseTime dbTime;

    private record DriverRow(
            String driverId,
            String lockStatus,
            @Nullable String activeSessionId,
            @Nullable String centerId,
            int normalLoad,
            int brokenLoad) {}

    @Transactional(readOnly = true)
    public Home execute(String driverId) {
        var driver = jdbc.sql("""
                select driver_id, lock_status, active_session_id, center_id, normal_load, broken_load
                  from driver
                 where driver_id = ?
                """)
                .param(driverId)
                .query(DriverRow.class)
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_DRIVER_NOT_FOUND));

        ActiveSession session = driver.activeSessionId() == null ? null : findSession(driver.activeSessionId());
        Center center = driver.centerId() == null ? null : findCenter(driver.centerId());
        int pendingScanCount =
                jdbc.sql("""
                select count(*)
                  from scan
                 where driver_id = ? and status = 'PROCESSING'
                """).param(driverId).query(Integer.class).single();

        OffsetDateTime nowKst = dbTime.now().atOffset(KST);
        LocalDate todayKst = nowKst.toLocalDate();
        OffsetDateTime dayStart = todayKst.atStartOfDay(SEOUL).toOffsetDateTime();
        OffsetDateTime dayEnd = todayKst.plusDays(1).atStartOfDay(SEOUL).toOffsetDateTime();
        Today today = jdbc.sql("""
                select coalesce(sum(case when scan_type = 'NORMAL_COLLECT' and not is_inspection then 1 else 0 end), 0) as collected_qty,
                       coalesce(sum(case when scan_type = 'NORMAL_DEPLOY' then 1 else 0 end), 0) as deployed_qty,
                       coalesce(sum(case when scan_type = 'RECOVER' or (scan_type = 'NORMAL_COLLECT' and is_inspection) then 1 else 0 end), 0) as recovered_count,
                       coalesce(sum(case when scan_type in ('CENTER_INTAKE', 'DIRECT_INTAKE') then 1 else 0 end), 0) as center_intake_count
                  from scan
                 where driver_id = :driverId
                   and status = 'CONFIRMED'
                   and scanned_at >= :dayStart
                   and scanned_at < :dayEnd
                """)
                .param("driverId", driverId)
                .param("dayStart", dayStart, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("dayEnd", dayEnd, Types.TIMESTAMP_WITH_TIMEZONE)
                .query(Today.class)
                .single();

        NextVisit nextVisit =
                driver.activeSessionId() == null ? null : findNextVisit(driverId, driver.activeSessionId());

        List<LocalTime> configuredTimes = jdbc.sql("""
                select departure_time
                  from relocation_departure_time
                 order by departure_time asc
                """)
                .query((rs, idx) -> rs.getObject("departure_time", LocalTime.class))
                .list();
        List<String> departureTimes =
                configuredTimes.stream().map(DEPARTURE_TIME_FORMAT::format).toList();
        OffsetDateTime nextDepartureAt = configuredTimes.stream()
                .map(time -> OffsetDateTime.of(todayKst, time, KST))
                .filter(departure -> !departure.isBefore(nowKst))
                .findFirst()
                .orElse(null);

        OffsetDateTime closureScheduledAt = jdbc.sql("""
                select scheduled_at
                  from tenant_snapshot
                 where singleton_id = 1 and scheduled_status = 'ENDED'
                """)
                .query((rs, idx) -> toKstRequired(rs.getObject("scheduled_at", OffsetDateTime.class)))
                .optional()
                .orElse(null);

        return new Home(
                driver.driverId(),
                driver.lockStatus(),
                session,
                center,
                driver.normalLoad(),
                driver.brokenLoad(),
                15 - driver.normalLoad() - driver.brokenLoad(),
                pendingScanCount,
                today,
                nextVisit,
                departureTimes,
                nextDepartureAt,
                closureScheduledAt);
    }

    private @Nullable ActiveSession findSession(String sessionId) {
        return jdbc.sql("""
                select session_id, status, started_at, scheduled_departure_at
                  from driver_session
                 where session_id = ?
                """)
                .param(sessionId)
                .query((rs, idx) -> new ActiveSession(
                        rs.getString("session_id"),
                        rs.getString("status"),
                        toKstRequired(rs.getObject("started_at", OffsetDateTime.class)),
                        toKst(rs.getObject("scheduled_departure_at", OffsetDateTime.class))))
                .optional()
                .orElse(null);
    }

    private @Nullable Center findCenter(String centerId) {
        return jdbc.sql("""
                select center_id, center_name, latitude, longitude
                  from center_copy
                 where center_id = ?
                """).param(centerId).query(Center.class).optional().orElse(null);
    }

    private @Nullable NextVisit findNextVisit(String driverId, String sessionId) {
        return jdbc.sql("""
                select visit_id, place_type, station_id, eta_at
                  from visit
                 where driver_id = :driverId
                   and session_id = :sessionId
                   and status in ('WORKING', 'PLANNED')
                 order by case when status = 'WORKING' then 0 else 1 end, visit_seq asc, visit_id asc
                 limit 1
                """)
                .param("driverId", driverId)
                .param("sessionId", sessionId)
                .query((rs, idx) -> new NextVisit(
                        rs.getString("visit_id"),
                        rs.getString("place_type"),
                        rs.getString("station_id"),
                        toKst(rs.getObject("eta_at", OffsetDateTime.class))))
                .optional()
                .orElse(null);
    }

    private static @Nullable OffsetDateTime toKst(@Nullable OffsetDateTime value) {
        return value == null ? null : value.withOffsetSameInstant(KST);
    }

    private static OffsetDateTime toKstRequired(OffsetDateTime value) {
        return value.withOffsetSameInstant(KST);
    }
}
