package com.moduta.fieldops.application.route;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_DRIVER_NOT_FOUND;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_SESSION_NOT_ACTIVE;

import com.moduta.common.core.error.BusinessException;
import com.moduta.fieldops.application.route.dto.RouteResult.LocationUpdated;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-06 배송기사 마지막 위치 갱신(API-FOP-23). */
@Service
@RequiredArgsConstructor
public class UpdateDriverLocation {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final BigDecimal MIN_LAT = BigDecimal.valueOf(-90);
    private static final BigDecimal MAX_LAT = BigDecimal.valueOf(90);
    private static final BigDecimal MIN_LON = BigDecimal.valueOf(-180);
    private static final BigDecimal MAX_LON = BigDecimal.valueOf(180);

    private final JdbcClient jdbc;

    private record DriverGpsRow(
            @Nullable String centerId,
            @Nullable String activeSessionId,
            @Nullable OffsetDateTime gpsUpdatedAt) {}

    @Transactional
    public LocationUpdated execute(
            String driverId,
            @Nullable BigDecimal latitude,
            @Nullable BigDecimal longitude,
            @Nullable OffsetDateTime measuredAt) {
        if (latitude == null
                || longitude == null
                || measuredAt == null
                || latitude.compareTo(MIN_LAT) < 0
                || latitude.compareTo(MAX_LAT) > 0
                || longitude.compareTo(MIN_LON) < 0
                || longitude.compareTo(MAX_LON) > 0) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }

        var driver = jdbc.sql("""
                select center_id, active_session_id, gps_updated_at
                  from driver
                 where driver_id = ?
                   for update
                """)
                .param(driverId)
                .query((rs, idx) -> {
                    OffsetDateTime updated = rs.getObject("gps_updated_at", OffsetDateTime.class);
                    return new DriverGpsRow(
                            rs.getString("center_id"),
                            rs.getString("active_session_id"),
                            updated == null ? null : updated.withOffsetSameInstant(KST));
                })
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_DRIVER_NOT_FOUND));

        if (driver.activeSessionId() == null) {
            throw new BusinessException(FOP_SESSION_NOT_ACTIVE);
        }

        OffsetDateTime measuredKst = measuredAt.withOffsetSameInstant(KST);
        OffsetDateTime storedAt;
        if (driver.gpsUpdatedAt() == null || measuredKst.isAfter(driver.gpsUpdatedAt())) {
            jdbc.sql("""
                    update driver
                       set last_latitude = :latitude,
                           last_longitude = :longitude,
                           gps_updated_at = :measuredAt
                     where driver_id = :driverId
                    """)
                    .param("latitude", latitude)
                    .param("longitude", longitude)
                    .param("measuredAt", measuredKst, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("driverId", driverId)
                    .update();
            storedAt = measuredKst;
        } else {
            storedAt = driver.gpsUpdatedAt();
        }

        Long planVersion = null;
        if (driver.centerId() != null) {
            planVersion = jdbc.sql("""
                    select plan_version
                      from center_state
                     where center_id = ?
                    """)
                    .param(driver.centerId())
                    .query(Long.class)
                    .optional()
                    .orElse(0L);
        }

        return new LocationUpdated(storedAt, planVersion);
    }
}
