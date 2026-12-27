package com.moduta.station.domain.station;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.error.BusinessException;
import jakarta.persistence.EntityManager;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STN-02·03 대여소 등록, 행정구역·반납처 검증과 변경 이력 저장. */
@Repository
@RequiredArgsConstructor
public class StationWriteRepository {
    private final JdbcClient jdbc;
    private final EntityManager entityManager;

    public record Registration(String actor, String key, String hash) {}

    public Optional<String> registered(Registration request) {
        return jdbc.sql("""
            SELECT station_id, registration_hash FROM station_change
            WHERE actor_ref=:actor AND registration_key=:key
            """)
                .param("actor", request.actor())
                .param("key", request.key())
                .query((rs, n) -> {
                    if (!request.hash().equals(rs.getString("registration_hash")))
                        throw new BusinessException(STN_KEY_CONFLICT);
                    return rs.getString("station_id");
                })
                .optional();
    }

    public void checkArea(StationInfo info) {
        try {
            boolean allowed = jdbc.sql("""
                SELECT is_active FROM admin_area
                WHERE district_code=:district AND admin_dong_code=:dong FOR SHARE
                """)
                    .param("district", info.districtCode())
                    .param("dong", info.adminDongCode())
                    .query(Boolean.class)
                    .optional()
                    .orElse(false);
            if (!allowed) {
                if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM admin_area)")
                        .query(Boolean.class)
                        .single()) throw new BusinessException(STN_AREA_UNAVAILABLE);
                throw new BusinessException(STN_INVALID_AREA);
            }
        } catch (DataAccessException e) {
            throw new BusinessException(STN_AREA_UNAVAILABLE);
        }
    }

    public void create(Station station, OffsetDateTime time) {
        entityManager.persist(station);
        entityManager.flush();
        jdbc.sql("INSERT INTO station_inventory(station_id,available_count,applied_at) VALUES (:id,0,:time)")
                .param("id", station.getStationId())
                .param("time", time)
                .update();
    }

    public boolean otherReturnStation(String id) {
        return jdbc.sql("""
            SELECT EXISTS (
                SELECT 1 FROM station s
                WHERE s.station_id<>:id AND s.status='OPERATING'
                AND EXISTS (SELECT 1 FROM beacon b WHERE b.station_id=s.station_id AND b.removed_at IS NULL)
            )
            """).param("id", id).query(Boolean.class).single();
    }

    public List<String> installedBeacons(String id) {
        return jdbc.sql("SELECT beacon_id FROM beacon WHERE station_id=:id AND removed_at IS NULL ORDER BY beacon_id")
                .param("id", id)
                .query(String.class)
                .list();
    }

    public void recordChange(
            Station station,
            String actorType,
            String actor,
            String reason,
            OffsetDateTime time,
            String fields,
            @Nullable Registration registration) {
        jdbc.sql("""
            INSERT INTO station_change(station_id,station_version,status,changed_fields,actor_type,actor_ref,
                registration_key,registration_hash,reason,changed_at)
            VALUES (:id,:version,:status,CAST(:fields AS jsonb),:actorType,:actor,:key,:hash,:reason,:time)
            """)
                .param("id", station.getStationId())
                .param("version", station.getStationVersion())
                .param("status", station.getStatus())
                .param("fields", fields)
                .param("actorType", actorType)
                .param("actor", actor)
                .param("key", registration == null ? null : registration.key())
                .param("hash", registration == null ? null : registration.hash())
                .param("reason", reason)
                .param("time", time)
                .update();
    }
}
