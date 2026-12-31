package com.moduta.rental.regional.domain.rental;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** billing의 처리 결과를 기다리는 확정 차수(ERD 3.5). 다시 보내기와 반영 지연을 다룬다. */
@Repository
@RequiredArgsConstructor
public class UnsettledFeeRepository {

    private final JdbcClient jdbc;

    /** 처리 결과와 관계없이 그 차수를 확정한 적이 있는지 */
    public boolean isConfirmed(String rentalId, int revision) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM rental_fee WHERE rental_id = :rentalId AND revision = :revision)
                """)
                .param("rentalId", rentalId)
                .param("revision", revision)
                .query(Boolean.class)
                .single();
    }

    /** 결과를 기다리는 차수가 남았는지 */
    public boolean hasUnsettled(String rentalId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM rental_fee WHERE rental_id = :rentalId AND billing_result IS NULL)
                """).param("rentalId", rentalId).query(Boolean.class).single();
    }

    /** 결과를 남기고 그 차수의 다시 보내기를 멈춘다. 이미 결과가 있으면 바꾸지 않는다. */
    public void settle(
            String rentalId, int revision, ChargeResult result, @Nullable String rejectReason, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE rental_fee
                SET billing_result = :result, reject_reason = :rejectReason, result_at = :now, next_send_at = NULL
                WHERE rental_id = :rentalId AND revision = :revision AND billing_result IS NULL
                """)
                .param("rentalId", rentalId)
                .param("revision", revision)
                .param("result", result.name())
                .param("rejectReason", rejectReason)
                .param("now", now)
                .update();
    }

    /** 반영된 차수보다 작은 차수의 다시 보내기를 멈춘다(D-RNT-74). */
    public void supersedeBelow(String rentalId, int appliedRevision, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE rental_fee SET billing_result = 'SUPERSEDED', result_at = :now, next_send_at = NULL
                WHERE rental_id = :rentalId AND revision < :revision AND billing_result IS NULL
                """)
                .param("rentalId", rentalId)
                .param("revision", appliedRevision)
                .param("now", now)
                .update();
    }

    /**
     * 다시 보낼 때가 된 차수. 대여마다 결과가 없는 가장 큰 차수만 본다.
     *
     * <p>새 대여를 막는 것부터, 보낼 시각이 오래된 순서다. 확정한 순서로 고르면 많이 밀렸을 때 뒤에 확정한 것이 차례를 얻지 못한다.
     */
    public List<DueFee> findDue(OffsetDateTime now, int limit) {
        return jdbc.sql("""
                SELECT f.rental_id, f.revision, f.next_send_at, f.send_count, b.is_blocking
                FROM rental_fee f
                JOIN rental r ON r.rental_id = f.rental_id
                CROSS JOIN LATERAL (
                    SELECT r.user_id IS NOT NULL
                       AND EXISTS (SELECT 1 FROM rental_fee o
                                   WHERE o.rental_id = f.rental_id AND o.revision = 1 AND o.amount > 0)
                       AND NOT EXISTS (SELECT 1 FROM rental_fee o
                                       WHERE o.rental_id = f.rental_id AND o.billing_result = 'APPLIED')
                       AS is_blocking
                ) b
                WHERE f.billing_result IS NULL AND f.next_send_at <= :now
                  AND NOT EXISTS (SELECT 1 FROM rental_fee o
                                  WHERE o.rental_id = f.rental_id AND o.revision > f.revision
                                    AND o.billing_result IS NULL)
                ORDER BY b.is_blocking DESC, f.next_send_at, f.rental_id
                LIMIT :limit
                """)
                .param("now", now)
                .param("limit", limit)
                .query((rs, row) -> new DueFee(
                        rs.getString("rental_id"),
                        rs.getInt("revision"),
                        rs.getObject("next_send_at", OffsetDateTime.class),
                        rs.getInt("send_count"),
                        rs.getBoolean("is_blocking")))
                .list();
    }

    /**
     * 다시 보낼 차례를 맡고 다음 시각으로 옮긴다.
     *
     * @return 0이면 그사이 다른 pod가 보냈거나 결과를 받았다
     */
    public int moveResendIfUnchanged(DueFee due, OffsetDateTime nextSendAt) {
        return jdbc.sql("""
                UPDATE rental_fee SET next_send_at = :nextSendAt, send_count = send_count + 1
                WHERE rental_id = :rentalId AND revision = :revision
                  AND billing_result IS NULL AND next_send_at = :readSendAt
                """)
                .param("rentalId", due.rentalId())
                .param("revision", due.revision())
                .param("readSendAt", due.nextSendAt())
                .param("nextSendAt", nextSendAt)
                .update();
    }

    /** 결과를 기다리는 대여를 센다. {@code confirmedUntil}까지 확정한 것만 본다. */
    public FeeBacklog countBacklog(OffsetDateTime confirmedUntil) {
        return jdbc.sql("""
                SELECT count(DISTINCT rental_id) AS pending_count, min(confirmed_at) AS oldest_confirmed_at
                FROM rental_fee WHERE billing_result IS NULL AND confirmed_at <= :confirmedUntil
                """)
                .param("confirmedUntil", confirmedUntil)
                .query(UnsettledFeeRepository::toBacklog)
                .single();
    }

    /** 두 pod가 같은 지연을 함께 알리지 않게 한다. 트랜잭션이 끝나면 풀린다. */
    public void lockDelayCheck() {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(current_schema() || ':fee-delay', 0))")
                .query()
                .singleRow();
    }

    /** ROOT에 마지막으로 알린 시각. 그 뒤 결과를 받은 차수도 본다. */
    public Optional<OffsetDateTime> findLastAlertedAt() {
        return jdbc.sql("""
                SELECT delay_alerted_at FROM rental_fee
                WHERE delay_alerted_at IS NOT NULL
                ORDER BY delay_alerted_at DESC
                LIMIT 1
                """).query(OffsetDateTime.class).optional();
    }

    /**
     * 그 시각에 알릴 때 결과를 기다리던 대여를 센다. {@code alertedAt}은 마지막으로 알린 시각이다.
     *
     * <p>많이 밀렸을 때 알리면 기다리던 대여가 모두 표시되므로, 그때도 많이 밀렸는지 이것으로 안다.
     */
    public FeeBacklog countAlertedBacklog(OffsetDateTime alertedAt) {
        return jdbc.sql("""
                SELECT count(DISTINCT rental_id) AS pending_count, min(confirmed_at) AS oldest_confirmed_at
                FROM rental_fee
                WHERE delay_alerted_at <= :alertedAt AND (billing_result IS NULL OR result_at >= :alertedAt)
                """)
                .param("alertedAt", alertedAt)
                .query(UnsettledFeeRepository::toBacklog)
                .single();
    }

    /**
     * 아직 알리지 않은 지연을 알린 것으로 표시한다. 결과를 반영하는 중인 차수는 기다리지 않고 다음 회차에 본다.
     *
     * @return 이번에 알릴 차수의 수
     */
    public int markAlerted(OffsetDateTime confirmedUntil, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE rental_fee f SET delay_alerted_at = :now
                FROM (SELECT rental_id, revision FROM rental_fee
                      WHERE billing_result IS NULL AND delay_alerted_at IS NULL AND confirmed_at <= :confirmedUntil
                      FOR NO KEY UPDATE SKIP LOCKED) d
                WHERE f.rental_id = d.rental_id AND f.revision = d.revision
                """)
                .param("confirmedUntil", confirmedUntil)
                .param("now", now)
                .update();
    }

    /** 요금 반영 지연 이상 건을 아직 남기지 않은 대여. 열린 것이 있거나 그 차수로 남긴 적이 있으면 뺀다. */
    public List<DelayedFee> findUnreportedDelays(OffsetDateTime confirmedUntil) {
        return jdbc.sql("""
                SELECT f.rental_id, r.bike_no, f.revision, f.confirmed_at
                FROM (SELECT DISTINCT ON (rental_id) rental_id, revision, confirmed_at
                      FROM rental_fee WHERE billing_result IS NULL AND confirmed_at <= :confirmedUntil
                      ORDER BY rental_id, revision DESC) f
                JOIN rental r ON r.rental_id = f.rental_id
                WHERE NOT EXISTS (SELECT 1 FROM anomaly a
                                  WHERE a.dedupe_key = 'FEE_DELAY:' || f.rental_id || ':' || f.revision)
                  AND NOT EXISTS (SELECT 1 FROM anomaly a
                                  WHERE a.anomaly_type = 'FEE_DELAY' AND a.status = 'OPEN'
                                    AND a.related_id = f.rental_id)
                ORDER BY f.confirmed_at, f.rental_id
                """)
                .param("confirmedUntil", confirmedUntil)
                .query((rs, row) -> new DelayedFee(
                        rs.getString("rental_id"),
                        rs.getString("bike_no"),
                        rs.getInt("revision"),
                        rs.getObject("confirmed_at", OffsetDateTime.class)))
                .list();
    }

    /** 아직 결과가 없으면 잠근다. 이상 건을 넣는 동안 결과를 반영하지 못하게 한다. */
    public boolean lockIfUnsettled(String rentalId, int revision) {
        return jdbc.sql("""
                SELECT revision FROM rental_fee
                WHERE rental_id = :rentalId AND revision = :revision AND billing_result IS NULL
                FOR NO KEY UPDATE
                """)
                .param("rentalId", rentalId)
                .param("revision", revision)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    private static FeeBacklog toBacklog(ResultSet rs, int row) throws SQLException {
        return new FeeBacklog(rs.getInt("pending_count"), rs.getObject("oldest_confirmed_at", OffsetDateTime.class));
    }
}
