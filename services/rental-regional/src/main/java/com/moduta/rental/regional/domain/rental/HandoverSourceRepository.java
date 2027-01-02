package com.moduta.rental.regional.domain.rental;

import com.moduta.rental.regional.domain.report.UserReport;
import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 철거 전에 넘길 원본(F-RNT-34). 대여와 이관 대여를 함께 읽는다. 끝나지 않은 대여는 {@link #countOpen()}으로 따로 센다. */
@Repository
@RequiredArgsConstructor
public class HandoverSourceRepository {

    private final JdbcClient jdbc;

    /** 끝나지 않은 대여의 수 */
    public int countOpen() {
        return jdbc.sql("SELECT count(*) FROM rental WHERE status <> 'ENDED'")
                .query(Integer.class)
                .single();
    }

    /** 모든 대여의 번호와 최종 차수. 번호 순서다. */
    public List<SourceRide> findAll() {
        return jdbc.sql("""
                SELECT rental_id AS ride_id, fee_revision FROM rental
                UNION ALL
                SELECT history_id, 0 FROM migrated_rental
                ORDER BY ride_id
                """)
                .query((rs, row) -> new SourceRide(rs.getString("ride_id"), rs.getInt("fee_revision")))
                .list();
    }

    /** 대여하거나 반납한 대여소의 번호 */
    public List<String> findStationIds() {
        return jdbc.sql("""
                SELECT rent_station_id AS station_id FROM rental
                UNION
                SELECT return_station_id FROM rental WHERE return_station_id IS NOT NULL
                UNION
                SELECT rent_station_id FROM migrated_rental
                UNION
                SELECT return_station_id FROM migrated_rental
                ORDER BY station_id
                """).query(String.class).list();
    }

    /** 그 번호들의 상세. 원본에 없는 번호는 빠진다. */
    public List<HandoverRide> findDetails(Collection<String> rideIds) {
        String[] ids = rideIds.toArray(String[]::new);
        Map<String, List<RentalFee>> fees = findFees(ids);
        Map<String, List<UserReport>> reports = findReports(ids);
        return jdbc.sql("""
                SELECT r.rental_id AS ride_id, r.user_id, r.bike_no, r.started_at, r.due_at, r.ended_at,
                       r.rent_station_id, r.return_station_id, r.end_reason, r.is_late_return, r.fee_revision,
                       f.amount AS fee_amount, CAST(NULL AS varchar) AS legacy_fee_unit, r.ended_at AS retained_from
                FROM rental r
                LEFT JOIN rental_fee f ON f.rental_id = r.rental_id AND f.revision = r.fee_revision
                WHERE r.rental_id = ANY(:ids) AND r.status = 'ENDED'
                UNION ALL
                SELECT history_id, user_id, bike_no, started_at, NULL, ended_at, rent_station_id, return_station_id,
                       end_reason, NULL, 0, legacy_fee, legacy_fee_unit, created_at
                FROM migrated_rental WHERE history_id = ANY(:ids)
                ORDER BY ride_id
                """)
                .param("ids", ids)
                .query((rs, row) -> toRide(rs, fees, reports))
                .list();
    }

    private Map<String, List<RentalFee>> findFees(String[] rentalIds) {
        Map<String, List<RentalFee>> fees = new HashMap<>();
        jdbc.sql("SELECT * FROM rental_fee WHERE rental_id = ANY(:ids) ORDER BY rental_id, revision")
                .param("ids", rentalIds)
                .query(rs -> {
                    fees.computeIfAbsent(rs.getString("rental_id"), id -> new ArrayList<>())
                            .add(new RentalFee(
                                    rs.getInt("revision"),
                                    rs.getInt("amount"),
                                    EndReason.valueOf(rs.getString("end_reason")),
                                    rs.getObject("ended_at", OffsetDateTime.class),
                                    rs.getString("correction_cause"),
                                    rs.getObject("confirmed_at", OffsetDateTime.class),
                                    rs.getString("billing_result")));
                });
        return fees;
    }

    /** 대여 요청 번호와 대여 번호가 같아 대여 요청을 대상으로 한 신고도 함께 나온다(API-RNT-10과 같음). */
    private Map<String, List<UserReport>> findReports(String[] rentalIds) {
        Map<String, List<UserReport>> reports = new HashMap<>();
        jdbc.sql("SELECT * FROM user_report WHERE target_id = ANY(:ids) ORDER BY target_id, reported_at, report_id")
                .param("ids", rentalIds)
                .query(rs -> {
                    reports.computeIfAbsent(rs.getString("target_id"), id -> new ArrayList<>())
                            .add(new UserReport(
                                    rs.getString("report_id"),
                                    ReportType.valueOf(rs.getString("report_type")),
                                    TargetType.valueOf(rs.getString("target_type")),
                                    rs.getObject("reported_at", OffsetDateTime.class),
                                    rs.getString("status"),
                                    rs.getString("resolution"),
                                    rs.getObject("resolved_at", OffsetDateTime.class)));
                });
        return reports;
    }

    private static HandoverRide toRide(
            ResultSet rs, Map<String, List<RentalFee>> fees, Map<String, List<UserReport>> reports)
            throws SQLException {
        String rideId = rs.getString("ride_id");
        return HandoverRide.builder()
                .rideId(rideId)
                .userId(rs.getString("user_id"))
                .bikeNo(rs.getString("bike_no"))
                .startedAt(rs.getObject("started_at", OffsetDateTime.class))
                .dueAt(rs.getObject("due_at", OffsetDateTime.class))
                .endedAt(rs.getObject("ended_at", OffsetDateTime.class))
                .rentStationId(rs.getString("rent_station_id"))
                .returnStationId(rs.getString("return_station_id"))
                .endReason(EndReason.valueOf(rs.getString("end_reason")))
                .lateReturn(rs.getObject("is_late_return", Boolean.class))
                .feeRevision(rs.getInt("fee_revision"))
                .feeAmount(rs.getObject("fee_amount", Integer.class))
                .legacyFeeUnit(rs.getString("legacy_fee_unit"))
                .fees(fees.getOrDefault(rideId, List.of()))
                .reports(reports.getOrDefault(rideId, List.of()))
                .retainedFrom(rs.getObject("retained_from", OffsetDateTime.class))
                .build();
    }
}
