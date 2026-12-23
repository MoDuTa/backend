package com.moduta.bike.domain;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-BIK-01·02 등록 근거와 종류 변경 이력 저장. */
@Repository
@RequiredArgsConstructor
public class BikeWriteRepository {
    private final JdbcClient jdbc;

    public record Registration(String bikeId, String bikeNo, BikeType initialType) {}

    public record LockedBike(String bikeId, String bikeNo, BikeType bikeType) {}

    public Optional<Registration> registered(String actor, String requestId) {
        return jdbc.sql("""
                SELECT bike_id, bike_no, registration_bike_type
                  FROM bike WHERE registered_by = :actor AND registration_request_id = :key
                """)
                .param("actor", actor)
                .param("key", requestId)
                .query((rs, row) ->
                        new Registration(rs.getString(1), rs.getString(2), BikeType.valueOf(rs.getString(3))))
                .optional();
    }

    public Registration insert(String id, String tenant, BikeType type, String actor, String key) {
        long next = jdbc.sql("SELECT nextval('bike_no_seq')").query(Long.class).single();
        String number = String.format(Locale.ROOT, "%s-%06d", tenant, next);
        jdbc.sql("""
                INSERT INTO bike (bike_id, bike_no, bike_type, registered_by, registration_request_id, registration_bike_type)
                VALUES (:id, :number, :type, :actor, :key, :type)
                """)
                .param("id", id)
                .param("number", number)
                .param("type", type.name())
                .param("actor", actor)
                .param("key", key)
                .update();
        return new Registration(id, number, type);
    }

    public Optional<LockedBike> lock(String ref) {
        return jdbc.sql("""
                SELECT bike_id, bike_no, bike_type FROM bike
                WHERE bike_id = :ref OR bike_no = :ref FOR UPDATE
                """)
                .param("ref", ref)
                .query((rs, row) -> new LockedBike(rs.getString(1), rs.getString(2), BikeType.valueOf(rs.getString(3))))
                .optional();
    }

    public void change(LockedBike bike, BikeType target, String changeId, String actor, String reason, Instant now) {
        var at = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        jdbc.sql("UPDATE bike SET bike_type = :type, updated_at = :at WHERE bike_id = :id")
                .param("type", target.name())
                .param("at", at)
                .param("id", bike.bikeId())
                .update();
        jdbc.sql("""
                INSERT INTO bike_type_change
                  (change_id,bike_id,before_type,after_type,changed_by,change_reason,created_at,updated_at)
                VALUES (:change,:id,:before,:after,:actor,:reason,:at,:at)
                """)
                .param("change", changeId)
                .param("id", bike.bikeId())
                .param("before", bike.bikeType().name())
                .param("after", target.name())
                .param("actor", actor)
                .param("reason", reason)
                .param("at", at)
                .update();
    }
}
