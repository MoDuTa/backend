package com.moduta.rental.regional.domain.rental;

import com.moduta.rental.regional.domain.copy.PolicyVersion;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여(ERD 3.4). */
@Repository
@RequiredArgsConstructor
public class RentalRepository {

    private final JdbcClient jdbc;

    /**
     * 대여를 만들고 요금 항목을 시도권의 정책 버전으로 고정한다(R-RNT-08).
     *
     * @param policy 사본에 그 버전이 없거나 요금 항목이 비었으면 null. 요금 확정만 미룬다(D-RNT-141)
     */
    public void insert(StartedRental rental, @Nullable PolicyVersion policy) {
        boolean isFixed = policy != null
                && policy.chargeUnitMinutes() != null
                && policy.unitFee() != null
                && policy.graceMinutes() != null
                && policy.theftHours() != null;
        @Nullable PolicyVersion fixed = isFixed ? policy : null;
        jdbc.sql("""
                INSERT INTO rental
                    (rental_id, user_id, bike_no, started_at, due_at, pass_id, rent_station_id, policy_version,
                     charge_unit_minutes, unit_fee, grace_minutes, fee_cap, theft_hours)
                VALUES (:id, :userId, :bikeNo, :startedAt, :dueAt, :passId, :stationId, :policyVersion,
                        :chargeUnitMinutes, :unitFee, :graceMinutes, :feeCap, :theftHours)
                """)
                .param("id", rental.rentalId())
                .param("userId", rental.userId())
                .param("bikeNo", rental.bikeNo())
                .param("startedAt", rental.startedAt())
                .param("dueAt", rental.dueAt())
                .param("passId", rental.passId())
                .param("stationId", rental.rentStationId())
                .param("policyVersion", fixed == null ? null : fixed.policyVersion())
                .param("chargeUnitMinutes", fixed == null ? null : fixed.chargeUnitMinutes())
                .param("unitFee", fixed == null ? null : fixed.unitFee())
                .param("graceMinutes", fixed == null ? null : fixed.graceMinutes())
                .param("feeCap", fixed == null ? null : fixed.feeCap())
                .param("theftHours", fixed == null ? null : fixed.theftHours())
                .update();
    }

    /** 대여의 시작과 반납 예정 시각 */
    public Optional<RentalPeriod> findPeriod(String rentalId) {
        return jdbc.sql("SELECT rental_id, started_at, due_at FROM rental WHERE rental_id = :rentalId")
                .param("rentalId", rentalId)
                .query((rs, row) -> new RentalPeriod(
                        rs.getString("rental_id"),
                        rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("due_at", OffsetDateTime.class)))
                .optional();
    }

    /** 아직 끝나지 않은 대여인지 */
    public boolean isOpen(String rentalId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM rental WHERE rental_id = :rentalId AND status <> 'ENDED')")
                .param("rentalId", rentalId)
                .query(Boolean.class)
                .single();
    }

    /**
     * 끝난 대여와, 끝나면서 확정한 요금. 끝나지 않았으면 비어 있다.
     *
     * <p>종료 기록과 첫 요금을 한 트랜잭션에서 넣으면 생성 시각이 같다. 다르면 요금 없이 끝난 뒤 나중에 확정한 것이다.
     */
    public Optional<RentalEnd> findEnd(String rentalId) {
        return jdbc.sql("""
                SELECT r.rental_id, r.ended_at, f.amount
                FROM rental r
                LEFT JOIN rental_end_record e ON e.rental_id = r.rental_id
                LEFT JOIN rental_fee f ON f.rental_id = r.rental_id AND f.revision = 1 AND f.created_at = e.created_at
                WHERE r.rental_id = :rentalId AND r.status = 'ENDED'
                """)
                .param("rentalId", rentalId)
                .query((rs, row) -> new RentalEnd(
                        rs.getString("rental_id"),
                        rs.getObject("ended_at", OffsetDateTime.class),
                        rs.getObject("amount", Integer.class)))
                .optional();
    }

    /** 이용 중이거나 연체인 대여. 탈퇴로 이용자를 지운 대여는 알릴 곳이 없어 뺀다. */
    public List<OpenRental> findOpen() {
        return jdbc.sql("""
                SELECT rental_id, user_id FROM rental
                WHERE status IN ('RIDING', 'OVERDUE') AND user_id IS NOT NULL
                ORDER BY rental_id
                """)
                .query((rs, row) -> new OpenRental(rs.getString("rental_id"), rs.getString("user_id")))
                .list();
    }
}
