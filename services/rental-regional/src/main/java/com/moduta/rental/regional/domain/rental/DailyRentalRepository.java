package com.moduta.rental.regional.domain.rental;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 날짜별 대조에 쓰는 대여(ERD 3.6). 날짜는 종료 기록에 남긴 한국 날짜다. 이관한 대여는 종료 기록이 없어 들지 않는다. */
@Repository
@RequiredArgsConstructor
public class DailyRentalRepository {

    private final JdbcClient jdbc;

    /** 시작 날짜별로 센다. 요금 없이 종료는 처음부터 그랬든 뒤에 바뀌었든 뺀다. 없는 날짜도 0으로 준다. */
    public List<DailyCount> countEnded(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT CAST(d.day AS date) AS started_on, coalesce(c.ended_count, 0) AS ended_count
                FROM generate_series(CAST(:from AS date), CAST(:to AS date), interval '1 day') AS d(day)
                LEFT JOIN (SELECT started_on, count(*) AS ended_count
                           FROM rental_end_record
                           WHERE started_on BETWEEN :from AND :to
                             AND NOT is_first_no_charge AND unused_fixed_on IS NULL
                           GROUP BY started_on) c ON c.started_on = CAST(d.day AS date)
                ORDER BY d.day
                """)
                .param("from", from)
                .param("to", to)
                .query((rs, row) ->
                        new DailyCount(rs.getObject("started_on", LocalDate.class), rs.getInt("ended_count")))
                .list();
    }

    public int count(DailyUsage usage, LocalDate date) {
        return jdbc.sql("SELECT count(*) FROM rental_end_record WHERE " + dateColumn(usage) + " = :date")
                .param("date", date)
                .query(Integer.class)
                .single();
    }

    /** 대여 번호 순으로 읽는다. */
    public List<DailyRental> find(DailyUsage usage, LocalDate date, @Nullable String afterRentalId, int limit) {
        String ended = usage == DailyUsage.FIRST_END
                ? """
                e.first_ended_at AS ended_at, e.first_return_station_id AS return_station_id,
                e.first_end_reason AS end_reason, e.is_first_late_return AS is_late_return,
                e.is_first_no_charge AS is_no_charge
                """
                : "r.ended_at, r.return_station_id, r.end_reason, r.is_late_return, r.is_no_charge";
        return jdbc.sql("""
                SELECT r.rental_id, r.user_id, r.started_at, r.rent_station_id, r.due_at, %s
                FROM rental_end_record e JOIN rental r ON r.rental_id = e.rental_id
                WHERE e.%s = :date
                  AND (CAST(:afterRentalId AS varchar) IS NULL OR e.rental_id > :afterRentalId)
                ORDER BY e.rental_id
                LIMIT :limit
                """.formatted(ended, dateColumn(usage)))
                .param("date", date)
                .param("afterRentalId", afterRentalId)
                .param("limit", limit)
                .query((rs, row) -> DailyRental.builder()
                        .rentalId(rs.getString("rental_id"))
                        .userId(rs.getString("user_id"))
                        .startedAt(rs.getObject("started_at", OffsetDateTime.class))
                        .rentStationId(rs.getString("rent_station_id"))
                        .dueAt(rs.getObject("due_at", OffsetDateTime.class))
                        .endedAt(rs.getObject("ended_at", OffsetDateTime.class))
                        .returnStationId(rs.getString("return_station_id"))
                        .endReason(rs.getString("end_reason"))
                        .lateReturn(rs.getBoolean("is_late_return"))
                        .noCharge(rs.getBoolean("is_no_charge"))
                        .correction(usage == DailyUsage.CORRECTED)
                        .build())
                .list();
    }

    public int countUnusedFixes(LocalDate date) {
        return jdbc.sql("SELECT count(*) FROM rental_end_record WHERE unused_fixed_on = :date")
                .param("date", date)
                .query(Integer.class)
                .single();
    }

    /** 대여 번호 순으로 읽는다. */
    public List<UnusedFix> findUnusedFixes(LocalDate date, @Nullable String afterRentalId, int limit) {
        return jdbc.sql("""
                SELECT rental_id, started_on FROM rental_end_record
                WHERE unused_fixed_on = :date
                  AND (CAST(:afterRentalId AS varchar) IS NULL OR rental_id > :afterRentalId)
                ORDER BY rental_id
                LIMIT :limit
                """)
                .param("date", date)
                .param("afterRentalId", afterRentalId)
                .param("limit", limit)
                .query((rs, row) ->
                        new UnusedFix(rs.getString("rental_id"), rs.getObject("started_on", LocalDate.class)))
                .list();
    }

    private static String dateColumn(DailyUsage usage) {
        return switch (usage) {
            case RECOUNT -> "started_on";
            case FIRST_END -> "first_recorded_on";
            case CORRECTED -> "resent_on";
        };
    }
}
