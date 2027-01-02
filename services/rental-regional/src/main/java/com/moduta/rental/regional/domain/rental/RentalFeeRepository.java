package com.moduta.rental.regional.domain.rental;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여 요금의 확정 차수(ERD 3.5). */
@Repository
@RequiredArgsConstructor
public class RentalFeeRepository {

    private static final String SELECT = """
            SELECT r.rental_id, r.user_id, r.pass_id, f.revision, f.amount, f.end_reason, r.started_at, f.ended_at,
                   f.return_station_id, f.is_no_charge, f.correction_cause, r.policy_version, f.confirmed_at
            FROM rental_fee f JOIN rental r ON r.rental_id = f.rental_id
            """;

    private final JdbcClient jdbc;

    /**
     * 확정한 차수를 넣는다.
     *
     * @param nextSendAt billing의 처리 결과가 없으면 다시 보낼 시각
     */
    public void insert(FeeConfirmation fee, OffsetDateTime nextSendAt) {
        jdbc.sql("""
                INSERT INTO rental_fee
                    (rental_id, revision, amount, end_reason, ended_at, return_station_id, is_no_charge,
                     correction_cause, confirmed_at, next_send_at)
                VALUES (:rentalId, :revision, :amount, :endReason, :endedAt, :returnStationId, :isNoCharge,
                        :correctionCause, :confirmedAt, :nextSendAt)
                """)
                .param("rentalId", fee.rentalId())
                .param("revision", fee.revision())
                .param("amount", fee.amount())
                .param("endReason", fee.endReason())
                .param("endedAt", fee.endedAt())
                .param("returnStationId", fee.returnStationId())
                .param("isNoCharge", fee.isNoCharge())
                .param("correctionCause", fee.correctionCause())
                .param("confirmedAt", fee.confirmedAt())
                .param("nextSendAt", nextSendAt)
                .update();
    }

    public Optional<FirstFee> findFirst(String rentalId) {
        return jdbc.sql("""
                SELECT r.rental_id, r.policy_version, f.amount, f.confirmed_at
                FROM rental r JOIN rental_fee f ON f.rental_id = r.rental_id AND f.revision = :revision
                WHERE r.rental_id = :rentalId
                """)
                .param("rentalId", rentalId)
                .param("revision", FirstFee.REVISION)
                .query((rs, row) -> new FirstFee(
                        rs.getString("rental_id"),
                        rs.getString("policy_version"),
                        rs.getInt("amount"),
                        rs.getObject("confirmed_at", OffsetDateTime.class)))
                .optional();
    }

    /** 다시 보낼 요금. billing이 최종 거절한 차수를 뺀 가장 큰 차수다(D-RNT-134). */
    public Optional<FeeConfirmation> findResendable(String rentalId) {
        return jdbc.sql(SELECT + """
                WHERE f.rental_id = :rentalId AND f.billing_result IS DISTINCT FROM 'REJECTED'
                ORDER BY f.revision DESC
                LIMIT 1
                """)
                .param("rentalId", rentalId)
                .query((rs, row) -> toConfirmation(rs))
                .optional();
    }

    /** 가장 큰 차수의 요금. 요금 미확정이면 비어 있다. */
    public Optional<FeeConfirmation> findLatest(String rentalId) {
        return jdbc.sql(SELECT + "WHERE f.rental_id = :rentalId ORDER BY f.revision DESC LIMIT 1")
                .param("rentalId", rentalId)
                .query((rs, row) -> toConfirmation(rs))
                .optional();
    }

    /** 다시 보낼 내용. 확정한 때와 같고, 그사이 탈퇴를 확정했으면 회원 번호만 비어 있다(D-RNT-184). */
    public FeeConfirmation get(String rentalId, int revision) {
        return jdbc.sql(SELECT + "WHERE f.rental_id = :rentalId AND f.revision = :revision")
                .param("rentalId", rentalId)
                .param("revision", revision)
                .query((rs, row) -> toConfirmation(rs))
                .single();
    }

    /**
     * 막힌 이용자의 재시도로 요금을 다시 보낼 차례를 맡는다(D-RNT-134).
     *
     * @return 0이면 {@code before} 뒤에 이미 다시 보냈다
     */
    public int markResentIfDue(String rentalId, OffsetDateTime now, OffsetDateTime before) {
        return jdbc.sql("""
                UPDATE rental SET fee_resent_at = :now
                WHERE rental_id = :rentalId AND (fee_resent_at IS NULL OR fee_resent_at <= :before)
                """)
                .param("rentalId", rentalId)
                .param("now", now)
                .param("before", before)
                .update();
    }

    private static FeeConfirmation toConfirmation(ResultSet rs) throws SQLException {
        return new FeeConfirmation(
                rs.getString("rental_id"),
                rs.getString("user_id"),
                rs.getString("pass_id"),
                rs.getInt("revision"),
                rs.getInt("amount"),
                rs.getString("end_reason"),
                rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("ended_at", OffsetDateTime.class),
                rs.getString("return_station_id"),
                rs.getBoolean("is_no_charge"),
                rs.getString("correction_cause"),
                rs.getString("policy_version"),
                rs.getObject("confirmed_at", OffsetDateTime.class));
    }
}
