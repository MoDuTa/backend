package com.moduta.rental.regional.domain.rental;

import com.moduta.rental.regional.domain.copy.PolicyVersion;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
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
        @Nullable FeeItems fixed = policy == null ? null : FeeItems.of(policy).orElse(null);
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

    /**
     * 대여를 잠그고 읽는다. 끝내거나 정정하는 쪽은 모두 이 행을 먼저 잠근 뒤 읽은 상태로 할 일을 고른다(ERD 3.4).
     *
     * <p>대여 요청 다음, 자전거 사본과 이용 정보보다 먼저 잠근다.
     */
    public Optional<Rental> findForUpdate(String rentalId) {
        return jdbc.sql("SELECT * FROM rental WHERE rental_id = :rentalId FOR UPDATE")
                .param("rentalId", rentalId)
                .query((rs, row) -> toRental(rs))
                .optional();
    }

    /** 한 메시지가 다루는 대여를 모두 잠근다. 자전거를 잠근 뒤 다른 대여를 기다리지 않게 번호 순으로 먼저 잠근다. */
    public void lockAll(Collection<String> rentalIds) {
        jdbc.sql("SELECT rental_id FROM rental WHERE rental_id = ANY(:ids) ORDER BY rental_id FOR UPDATE")
                .param("ids", rentalIds.toArray(String[]::new))
                .query(String.class)
                .list();
    }

    /** 잠그지 않고 읽는다. */
    public Optional<Rental> find(String rentalId) {
        return jdbc.sql("SELECT * FROM rental WHERE rental_id = :rentalId")
                .param("rentalId", rentalId)
                .query((rs, row) -> toRental(rs))
                .optional();
    }

    /**
     * 이용 중이거나 연체인 대여를 끝낸다. 도난 보류도 풀고, 도난 전환이면 전환한 시각을 남긴다.
     *
     * @param isFeeConfirmed 요금을 함께 확정하는지. 아니면 요금 미확정으로 남긴다(S3 E1)
     * @return 0이면 이미 끝난 대여다
     */
    public int endIfOpen(String rentalId, RideEnd end, boolean isFeeConfirmed) {
        return bind("""
                UPDATE rental
                SET status = 'ENDED', end_reason = :endReason, ended_at = :endedAt, return_station_id = :stationId,
                    is_late_return = :isLate, is_no_charge = :isNoCharge, is_theft_hold = false,
                    theft_converted_at = CASE WHEN :endReason = 'THEFT_CONVERTED'
                                              THEN CAST(:endedAt AS timestamptz) END,
                    fee_revision = CASE WHEN :isFeeConfirmed THEN 1
                    ELSE 0 END, is_fee_pending = NOT :isFeeConfirmed
                WHERE rental_id = :rentalId AND status <> 'ENDED'
                """, rentalId, end).param("isFeeConfirmed", isFeeConfirmed).update();
    }

    /**
     * 끝난 대여의 종료 값을 정정하고 확정 차수를 올린다(S4). 요금 미확정이면 차수는 0 그대로다.
     *
     * @param before 잠그고 읽은 대여
     * @return 0이면 읽은 뒤에 종료 값이 바뀌었다
     */
    public int correctIfUnchanged(Rental before, RideEnd end) {
        return bind("""
                UPDATE rental
                SET end_reason = :endReason, ended_at = :endedAt, return_station_id = :stationId,
                    is_late_return = :isLate, is_no_charge = :isNoCharge, fee_revision = CASE WHEN fee_revision = 0 THEN 0
                    ELSE fee_revision + 1 END
                WHERE rental_id = :rentalId AND end_reason = :beforeReason AND ended_at = :beforeEndedAt
                  AND fee_revision = :beforeRevision
                """, before.rentalId(), end)
                .param(
                        "beforeReason",
                        Objects.requireNonNull(before.endReason()).name())
                .param("beforeEndedAt", before.endedAt())
                .param("beforeRevision", before.feeRevision())
                .update();
    }

    /** 처리 전 신고가 있는 대여의 도난 전환을 미룬다(R-RNT-11). 0이면 이미 끝난 대여다. */
    public int holdTheftIfOpen(String rentalId) {
        return jdbc.sql("UPDATE rental SET is_theft_hold = true WHERE rental_id = :rentalId AND status <> 'ENDED'")
                .param("rentalId", rentalId)
                .update();
    }

    /** 신고를 보정 없이 닫은 대여의 도난 보류를 푼다. 끝난 대여는 끝날 때 이미 풀었다. */
    public void releaseTheftHold(String rentalId) {
        jdbc.sql("UPDATE rental SET is_theft_hold = false WHERE rental_id = :rentalId AND is_theft_hold")
                .param("rentalId", rentalId)
                .update();
    }

    /** 그 자전거로 이 대여보다 뒤에 시작한 대여가 있는지 */
    public boolean hasLaterRental(Rental rental) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM rental
                               WHERE bike_no = :bikeNo AND started_at >= :startedAt AND rental_id <> :rentalId)
                """)
                .param("bikeNo", rental.bikeNo())
                .param("startedAt", rental.startedAt())
                .param("rentalId", rental.rentalId())
                .query(Boolean.class)
                .single();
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

    /**
     * 끝난 대여를 잠그고 읽는다. 늦게 온 잠금 기록이 종료 시각을 바꾸는 것과 차례를 세운다(ERD 3.4). 끝나지 않았으면 비어 있다.
     *
     * <p>{@code FOR UPDATE}로 잠그면 외래 키로 이 대여를 가리키는 행을 넣는 쪽까지 기다리게 한다.
     */
    public Optional<EndedRental> findEndedForUpdate(String rentalId) {
        return jdbc.sql("""
                SELECT rental_id, user_id, pass_id, started_at, due_at, ended_at, end_reason, return_station_id,
                       is_no_charge, is_fee_pending
                FROM rental WHERE rental_id = :rentalId AND status = 'ENDED'
                FOR NO KEY UPDATE
                """)
                .param("rentalId", rentalId)
                .query((rs, row) -> new EndedRental(
                        rs.getString("rental_id"),
                        rs.getString("user_id"),
                        rs.getString("pass_id"),
                        rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("due_at", OffsetDateTime.class),
                        rs.getObject("ended_at", OffsetDateTime.class),
                        rs.getString("end_reason"),
                        rs.getString("return_station_id"),
                        rs.getBoolean("is_no_charge"),
                        rs.getBoolean("is_fee_pending")))
                .optional();
    }

    /** 잠근 요금 미확정 대여에 요금 항목을 고정하고 첫 차수를 확정했다고 남긴다. 늦은 반납도 그 유예시간으로 다시 정한다(D-RNT-133). */
    public void fixPendingFee(String rentalId, FeeItems items, boolean isLateReturn) {
        jdbc.sql("""
                UPDATE rental
                SET policy_version = :policyVersion, charge_unit_minutes = :chargeUnitMinutes, unit_fee = :unitFee,
                    grace_minutes = :graceMinutes, fee_cap = :feeCap, theft_hours = :theftHours,
                    is_late_return = :isLateReturn, fee_revision = :revision, is_fee_pending = false
                WHERE rental_id = :rentalId
                """)
                .param("rentalId", rentalId)
                .param("policyVersion", items.policyVersion())
                .param("chargeUnitMinutes", items.chargeUnitMinutes())
                .param("unitFee", items.unitFee())
                .param("graceMinutes", items.graceMinutes())
                .param("feeCap", items.feeCap())
                .param("theftHours", items.theftHours())
                .param("isLateReturn", isLateReturn)
                .param("revision", FirstFee.REVISION)
                .update();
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

    private JdbcClient.StatementSpec bind(String sql, String rentalId, RideEnd end) {
        return jdbc.sql(sql)
                .param("rentalId", rentalId)
                .param("endReason", end.reason().name())
                .param("endedAt", end.endedAt())
                .param("stationId", end.returnStationId())
                .param("isLate", end.isLateReturn())
                .param("isNoCharge", end.isNoCharge());
    }

    private static Rental toRental(ResultSet rs) throws SQLException {
        @Nullable String endReason = rs.getString("end_reason");
        return new Rental(
                rs.getString("rental_id"),
                rs.getString("user_id"),
                rs.getString("bike_no"),
                RentalStatus.valueOf(rs.getString("status")),
                rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("due_at", OffsetDateTime.class),
                rs.getString("pass_id"),
                rs.getString("rent_station_id"),
                toFeeItems(rs),
                endReason == null ? null : EndReason.valueOf(endReason),
                rs.getObject("ended_at", OffsetDateTime.class),
                rs.getString("return_station_id"),
                rs.getObject("theft_converted_at", OffsetDateTime.class),
                rs.getInt("fee_revision"),
                rs.getBoolean("is_no_charge"),
                rs.getBoolean("is_theft_hold"));
    }

    /** 요금 항목은 한꺼번에 고정하므로 정책 버전이 없으면 모두 없다. */
    private static @Nullable FeeItems toFeeItems(ResultSet rs) throws SQLException {
        @Nullable String policyVersion = rs.getString("policy_version");
        return policyVersion == null
                ? null
                : new FeeItems(
                        policyVersion,
                        rs.getInt("charge_unit_minutes"),
                        rs.getInt("unit_fee"),
                        rs.getInt("grace_minutes"),
                        rs.getObject("fee_cap", Integer.class),
                        rs.getInt("theft_hours"));
    }
}
