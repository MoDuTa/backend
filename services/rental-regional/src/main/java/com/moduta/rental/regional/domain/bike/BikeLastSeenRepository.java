package com.moduta.rental.regional.domain.bike;

import com.moduta.rental.regional.domain.device.Position;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 단말이 LTE로 알려 준 자전거의 마지막 값(ERD 3.12). 이미 반영한 것보다 앞서 보낸 값은 반영하지 않는다. */
@Repository
@RequiredArgsConstructor
public class BikeLastSeenRepository {

    private final JdbcClient jdbc;

    /**
     * 위치 확인 시각과 LTE 수신 시각을 올린다. 이미 더 늦으면 되돌리지 않는다.
     *
     * @param sentAt 단말이 메시지를 보낸 시각
     * @return LTE 수신 시각이 올랐으면 1
     */
    public int touchIfNewer(String bikeNo, OffsetDateTime sentAt) {
        return jdbc.sql("""
                INSERT INTO bike_last_seen AS seen (bike_no, located_at, lte_received_at)
                VALUES (:bikeNo, :sentAt, :sentAt)
                ON CONFLICT (bike_no) DO UPDATE
                SET located_at = GREATEST(seen.located_at, EXCLUDED.located_at),
                    lte_received_at = EXCLUDED.lte_received_at
                WHERE seen.lte_received_at IS NULL OR seen.lte_received_at < EXCLUDED.lte_received_at
                """).param("bikeNo", bikeNo).param("sentAt", sentAt).update();
    }

    /**
     * 상태 보고의 값을 모두 바꾼다. 비콘을 인식하지 못한 보고면 앞서 저장한 비콘을 지운다. 행이 있어야 하므로 {@link #touchIfNewer} 다음에 부른다.
     *
     * <p>LTE 수신 시각이 아니라 상태 보고끼리의 순서로 가린다. 거의 같은 때 보낸 사건 메시지가 먼저 반영돼도 이 값들은 바꿔야 한다.
     *
     * @return 더 늦게 보낸 상태 보고를 이미 반영했으면 0
     */
    public int updateStatusIfNewer(BikeSeen bike) {
        @Nullable Position position = bike.position();
        return jdbc.sql("""
                UPDATE bike_last_seen
                SET last_latitude = COALESCE(:latitude, last_latitude),
                    last_longitude = COALESCE(:longitude, last_longitude),
                    status_reported_at = :reportedAt,
                    seen_beacon_id = :beaconId, beacon_seen_at = :beaconSeenAt,
                    other_tenant_id = :otherTenantId, other_beacon_id = :otherBeaconId,
                    is_locked = :isLocked, battery_percent = :batteryPercent
                WHERE bike_no = :bikeNo AND (status_reported_at IS NULL OR status_reported_at < :reportedAt)
                """)
                .param("bikeNo", bike.bikeNo())
                .param("latitude", position == null ? null : position.latitude())
                .param("longitude", position == null ? null : position.longitude())
                .param("reportedAt", bike.reportedAt())
                .param("beaconId", bike.beaconId())
                .param("beaconSeenAt", bike.beaconSeenAt())
                .param("otherTenantId", bike.otherTenantId())
                .param("otherBeaconId", bike.otherBeaconId())
                .param("isLocked", bike.isLocked())
                .param("batteryPercent", bike.batteryPercent())
                .update();
    }
}
