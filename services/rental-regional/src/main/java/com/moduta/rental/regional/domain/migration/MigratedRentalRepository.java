package com.moduta.rental.regional.domain.migration;

import com.moduta.rental.regional.domain.rental.EndReason;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 이관 대여(ERD 3.33). */
@Repository
@RequiredArgsConstructor
public class MigratedRentalRepository {

    private final JdbcClient jdbc;

    /** 같은 원본으로 저장한 건. 지자체는 스키마로 정해진다. */
    public Optional<MigratedRental> findByOrigin(String legacyOrgId, String legacyRentalId) {
        return jdbc.sql("SELECT * FROM migrated_rental WHERE legacy_org_id = :orgId AND legacy_rental_id = :rentalId")
                .param("orgId", legacyOrgId)
                .param("rentalId", legacyRentalId)
                .query(MigratedRentalRepository::toRental)
                .optional();
    }

    public List<MigratedRental> findAll(Collection<String> historyIds) {
        return jdbc.sql("SELECT * FROM migrated_rental WHERE history_id = ANY(:historyIds)")
                .param("historyIds", historyIds.toArray(String[]::new))
                .query(MigratedRentalRepository::toRental)
                .list();
    }

    /** 본인의 이관 대여 */
    public Optional<MigratedRental> findMine(String historyId, String userId) {
        return jdbc.sql("SELECT * FROM migrated_rental WHERE history_id = :historyId AND user_id = :userId")
                .param("historyId", historyId)
                .param("userId", userId)
                .query(MigratedRentalRepository::toRental)
                .optional();
    }

    /** 이관 대여를 저장한다. 같은 원본의 다른 요청이 먼저 저장했으면 0이다. */
    public int insertIfAbsent(MigratedRental rental) {
        return jdbc.sql("""
                INSERT INTO migrated_rental
                    (history_id, legacy_org_id, legacy_rental_id, user_id, bike_no, rent_station_id, return_station_id,
                     started_at, ended_at, end_reason, legacy_fee, legacy_fee_unit, content_hash, created_at)
                VALUES (:historyId, :legacyOrgId, :legacyRentalId, :userId, :bikeNo, :rentStationId, :returnStationId,
                        :startedAt, :endedAt, :endReason, :legacyFee, :legacyFeeUnit, :contentHash, :savedAt)
                ON CONFLICT (legacy_org_id, legacy_rental_id) DO NOTHING
                """)
                .param("historyId", rental.getHistoryId())
                .param("legacyOrgId", rental.getLegacyOrgId())
                .param("legacyRentalId", rental.getLegacyRentalId())
                .param("userId", rental.getUserId())
                .param("bikeNo", rental.getBikeNo())
                .param("rentStationId", rental.getRentStationId())
                .param("returnStationId", rental.getReturnStationId())
                .param("startedAt", rental.getStartedAt())
                .param("endedAt", rental.getEndedAt())
                .param("endReason", rental.getEndReason().name())
                .param("legacyFee", rental.getLegacyFee())
                .param("legacyFeeUnit", rental.getLegacyFeeUnit())
                .param("contentHash", rental.getContentHash())
                .param("savedAt", rental.getSavedAt())
                .update();
    }

    private static MigratedRental toRental(ResultSet rs, int row) throws SQLException {
        return MigratedRental.builder()
                .historyId(rs.getString("history_id"))
                .userId(rs.getString("user_id"))
                .legacyOrgId(rs.getString("legacy_org_id"))
                .legacyRentalId(rs.getString("legacy_rental_id"))
                .bikeNo(rs.getString("bike_no"))
                .rentStationId(rs.getString("rent_station_id"))
                .returnStationId(rs.getString("return_station_id"))
                .startedAt(rs.getObject("started_at", OffsetDateTime.class))
                .endedAt(rs.getObject("ended_at", OffsetDateTime.class))
                .endReason(EndReason.valueOf(rs.getString("end_reason")))
                .legacyFee(rs.getObject("legacy_fee", Integer.class))
                .legacyFeeUnit(rs.getString("legacy_fee_unit"))
                .contentHash(rs.getString("content_hash"))
                .savedAt(rs.getObject("created_at", OffsetDateTime.class))
                .build();
    }
}
