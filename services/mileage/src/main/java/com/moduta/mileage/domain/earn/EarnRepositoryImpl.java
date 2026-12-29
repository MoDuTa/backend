package com.moduta.mileage.domain.earn;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-MIL-03·04·06 대여 적립·계정·원장 저장소 구현. */
@Repository
@RequiredArgsConstructor
class EarnRepositoryImpl implements EarnRepository {

    private final JdbcClient jdbc;

    @Override
    public boolean insertRentalEarnIfAbsent(RentalEarnInsert row) {
        int inserted = jdbc.sql("""
                        INSERT INTO rental_earn (
                            rental_id, tenant_id, user_id, status, is_waiting_budget, is_waiting_history,
                            received_at, source, first_received_at, first_record_date, first_end_reason,
                            correction_received_at, correction_record_date, is_correction_applied,
                            end_reason, is_late_return, ride_started_at, rent_station_id,
                            returned_at, return_station_id, due_at
                        )
                        VALUES (
                            :rentalId, :tenantId, :userId, 'WAITING', true, false,
                            :receivedAt, :source, :firstReceivedAt, :firstRecordDate, :firstEndReason,
                            :corrReceivedAt, :corrRecordDate, false,
                            :endReason, :lateReturn, :rideStartedAt, :rentStationId,
                            :returnedAt, :returnStationId, :dueAt
                        )
                        ON CONFLICT (rental_id) DO NOTHING
                        """)
                .param("rentalId", row.rentalId())
                .param("tenantId", row.tenantId())
                .param("userId", row.userId())
                .param("receivedAt", Timestamp.from(row.receivedAt()))
                .param("source", row.source())
                .param("firstReceivedAt", toTs(row.firstReceivedAt()))
                .param("firstRecordDate", toDate(row.firstRecordDate()))
                .param("firstEndReason", row.firstEndReason())
                .param("corrReceivedAt", toTs(row.correctionReceivedAt()))
                .param("corrRecordDate", toDate(row.correctionRecordDate()))
                .param("endReason", row.endReason())
                .param("lateReturn", row.lateReturn())
                .param("rideStartedAt", Timestamp.from(row.rideStartedAt()))
                .param("rentStationId", row.rentStationId())
                .param("returnedAt", toTs(row.returnedAt()))
                .param("returnStationId", row.returnStationId())
                .param("dueAt", toTs(row.dueAt()))
                .update();
        return inserted == 1;
    }

    @Override
    public Optional<RentalEarnRow> lockRentalEarn(String rentalId) {
        return jdbc.sql("""
                        SELECT rental_id, tenant_id, user_id, status, is_waiting_budget, is_waiting_history,
                               received_at, first_received_at, first_record_date,
                               correction_received_at, correction_record_date, is_correction_applied,
                               end_reason, is_late_return, ride_started_at, rent_station_id,
                               returned_at, return_station_id, skip_reason,
                               rent_applied_no, rent_ai_amount, rent_paid, rent_zero_reason,
                               return_applied_no, return_ai_amount, return_paid, return_zero_reason,
                               is_notified
                        FROM rental_earn
                        WHERE rental_id = :rentalId
                        FOR UPDATE
                        """)
                .param("rentalId", rentalId)
                .query(EarnRepositoryImpl::mapRentalEarnRow)
                .optional();
    }

    @Override
    public void fillLateFirstMetadata(
            String rentalId, Instant firstReceivedAt, LocalDate firstRecordDate, String firstEndReason) {
        jdbc.sql("""
                        UPDATE rental_earn
                        SET first_received_at = :firstReceivedAt,
                            first_record_date = :firstRecordDate,
                            first_end_reason = :firstEndReason
                        WHERE rental_id = :rentalId
                          AND first_received_at IS NULL
                        """)
                .param("firstReceivedAt", Timestamp.from(firstReceivedAt))
                .param("firstRecordDate", Date.valueOf(firstRecordDate))
                .param("firstEndReason", firstEndReason)
                .param("rentalId", rentalId)
                .update();
    }

    @Override
    public void applyCorrectionMetadata(
            String rentalId,
            Instant correctionReceivedAt,
            LocalDate correctionRecordDate,
            String endReason,
            boolean lateReturn,
            @Nullable Instant returnedAt,
            @Nullable String returnStationId) {
        jdbc.sql("""
                        UPDATE rental_earn
                        SET correction_received_at = COALESCE(correction_received_at, :corrReceivedAt),
                            correction_record_date = COALESCE(correction_record_date, :corrRecordDate),
                            end_reason = :endReason,
                            is_late_return = :lateReturn,
                            returned_at = :returnedAt,
                            return_station_id = :returnStationId
                        WHERE rental_id = :rentalId
                        """)
                .param("corrReceivedAt", Timestamp.from(correctionReceivedAt))
                .param("corrRecordDate", Date.valueOf(correctionRecordDate))
                .param("endReason", endReason)
                .param("lateReturn", lateReturn)
                .param("returnedAt", toTs(returnedAt))
                .param("returnStationId", returnStationId)
                .param("rentalId", rentalId)
                .update();
    }

    @Override
    public void fillCorrectionReceivedOnly(
            String rentalId, Instant correctionReceivedAt, LocalDate correctionRecordDate) {
        jdbc.sql("""
                        UPDATE rental_earn
                        SET correction_received_at = COALESCE(correction_received_at, :corrReceivedAt),
                            correction_record_date = COALESCE(correction_record_date, :corrRecordDate)
                        WHERE rental_id = :rentalId
                          AND correction_received_at IS NULL
                        """)
                .param("corrReceivedAt", Timestamp.from(correctionReceivedAt))
                .param("corrRecordDate", Date.valueOf(correctionRecordDate))
                .param("rentalId", rentalId)
                .update();
    }

    @Override
    public void alignFirstRecordDate(String rentalId, LocalDate firstRecordDate) {
        jdbc.sql("""
                        UPDATE rental_earn
                        SET first_record_date = :firstRecordDate
                        WHERE rental_id = :rentalId
                          AND first_received_at IS NOT NULL
                          AND first_record_date IS DISTINCT FROM :firstRecordDate
                        """)
                .param("firstRecordDate", Date.valueOf(firstRecordDate))
                .param("rentalId", rentalId)
                .update();
    }

    @Override
    public void alignCorrectionRecordDate(String rentalId, LocalDate correctionRecordDate) {
        jdbc.sql("""
                        UPDATE rental_earn
                        SET correction_record_date = :corrRecordDate
                        WHERE rental_id = :rentalId
                          AND correction_received_at IS NOT NULL
                          AND correction_record_date IS DISTINCT FROM :corrRecordDate
                        """)
                .param("corrRecordDate", Date.valueOf(correctionRecordDate))
                .param("rentalId", rentalId)
                .update();
    }

    @Override
    public void markWaiting(String rentalId, boolean waitingBudget, boolean waitingHistory) {
        jdbc.sql("""
                        UPDATE rental_earn
                        SET status = 'WAITING',
                            is_waiting_budget = :wb,
                            is_waiting_history = :wh,
                            skip_reason = NULL,
                            rent_applied_no = NULL,
                            rent_target_seq = NULL,
                            rent_ai_amount = NULL,
                            rent_paid = NULL,
                            rent_zero_reason = NULL,
                            return_applied_no = NULL,
                            return_target_seq = NULL,
                            return_ai_amount = NULL,
                            return_paid = NULL,
                            return_zero_reason = NULL,
                            potential_amount = NULL,
                            potential_month = NULL,
                            is_notified = false,
                            processed_at = NULL
                        WHERE rental_id = :rentalId
                        """)
                .param("wb", waitingBudget)
                .param("wh", waitingHistory)
                .param("rentalId", rentalId)
                .update();
    }

    @Override
    public void markDone(RentalEarnDoneUpdate u) {
        jdbc.sql("""
                        UPDATE rental_earn
                        SET status = 'DONE',
                            is_waiting_budget = false,
                            is_waiting_history = false,
                            is_correction_applied = :corrApplied,
                            skip_reason = :skipReason,
                            rent_applied_no = :rentAppliedNo,
                            rent_target_seq = :rentTargetSeq,
                            rent_ai_amount = :rentAi,
                            rent_paid = :rentPaid,
                            rent_zero_reason = :rentZeroReason,
                            return_applied_no = :returnAppliedNo,
                            return_target_seq = :returnTargetSeq,
                            return_ai_amount = :returnAi,
                            return_paid = :returnPaid,
                            return_zero_reason = :returnZeroReason,
                            potential_amount = :potentialAmount,
                            potential_month = :potentialMonth,
                            is_notified = :notified,
                            processed_at = :processedAt
                        WHERE rental_id = :rentalId
                        """)
                .param("corrApplied", u.correctionApplied())
                .param("skipReason", u.skipReason())
                .param("rentAppliedNo", u.rentAppliedNo())
                .param("rentTargetSeq", u.rentTargetSeq())
                .param("rentAi", u.rentAiAmount())
                .param("rentPaid", u.rentPaid())
                .param("rentZeroReason", u.rentZeroReason())
                .param("returnAppliedNo", u.returnAppliedNo())
                .param("returnTargetSeq", u.returnTargetSeq())
                .param("returnAi", u.returnAiAmount())
                .param("returnPaid", u.returnPaid())
                .param("returnZeroReason", u.returnZeroReason())
                .param("potentialAmount", u.potentialAmount())
                .param("potentialMonth", toDate(u.potentialMonth()))
                .param("notified", u.notified())
                .param("processedAt", Timestamp.from(u.processedAt()))
                .param("rentalId", u.rentalId())
                .update();
    }

    @Override
    public List<String> findWaitingBudgetRentalIds(String tenantId) {
        return jdbc.sql("""
                        SELECT rental_id
                        FROM rental_earn
                        WHERE tenant_id = :tid AND status = 'WAITING' AND is_waiting_budget
                        ORDER BY received_at ASC, rental_id ASC
                        """).param("tid", tenantId).query(String.class).list();
    }

    @Override
    public List<String> findWaitingHistoryRentalIds(String tenantId) {
        return jdbc.sql("""
                        SELECT rental_id
                        FROM rental_earn
                        WHERE tenant_id = :tid AND status = 'WAITING' AND is_waiting_history
                        ORDER BY received_at ASC, rental_id ASC
                        """).param("tid", tenantId).query(String.class).list();
    }

    @Override
    public List<String> findTenantsWithWaitingBudget() {
        return jdbc.sql("""
                        SELECT DISTINCT tenant_id
                        FROM rental_earn
                        WHERE status = 'WAITING' AND is_waiting_budget
                        ORDER BY tenant_id ASC
                        """).query(String.class).list();
    }

    @Override
    public MileageAccountRow lockOrCreateAccount(String userId) {
        jdbc.sql("INSERT INTO mileage_account (user_id) VALUES (:uid) ON CONFLICT (user_id) DO NOTHING")
                .param("uid", userId)
                .update();
        return jdbc.sql("""
                        SELECT user_id, earned_balance, migrated_balance, held_earned, held_migrated, is_withdrawn
                        FROM mileage_account
                        WHERE user_id = :uid
                        FOR UPDATE
                        """)
                .param("uid", userId)
                .query(EarnRepositoryImpl::mapAccountRow)
                .single();
    }

    @Override
    public Optional<MileageAccountRow> findAccount(String userId) {
        return jdbc.sql("""
                        SELECT user_id, earned_balance, migrated_balance, held_earned, held_migrated, is_withdrawn
                        FROM mileage_account
                        WHERE user_id = :uid
                        """)
                .param("uid", userId)
                .query(EarnRepositoryImpl::mapAccountRow)
                .optional();
    }

    @Override
    public void addEarnedBalance(String userId, long delta) {
        jdbc.sql("UPDATE mileage_account SET earned_balance = earned_balance + :delta WHERE user_id = :uid")
                .param("delta", delta)
                .param("uid", userId)
                .update();
    }

    @Override
    public int sumDailyEarned(String userId, LocalDate limitDate) {
        Integer sum = jdbc.sql("""
                        SELECT COALESCE(SUM(amount), 0)
                        FROM mileage_ledger
                        WHERE user_id = :uid AND entry_type = 'EARN' AND limit_date = :limitDate
                        """)
                .param("uid", userId)
                .param("limitDate", Date.valueOf(limitDate))
                .query(Integer.class)
                .single();
        return sum == null ? 0 : sum;
    }

    @Override
    public int sumMonthlyEarned(String userId, LocalDate firstDayOfMonth, LocalDate nextMonthFirstDay) {
        Integer sum = jdbc.sql("""
                        SELECT COALESCE(SUM(amount), 0)
                        FROM mileage_ledger
                        WHERE user_id = :uid
                          AND entry_type = 'EARN'
                          AND limit_date >= :fromDate
                          AND limit_date < :toDate
                        """)
                .param("uid", userId)
                .param("fromDate", Date.valueOf(firstDayOfMonth))
                .param("toDate", Date.valueOf(nextMonthFirstDay))
                .query(Integer.class)
                .single();
        return sum == null ? 0 : sum;
    }

    @Override
    public boolean insertEarnLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int amount,
            Instant occurredAt,
            String rentalId,
            EarnSide earnSide,
            String stationId,
            LocalDate limitDate) {
        int inserted = jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, entry_type, tenant_id, amount, earned_delta, migrated_delta,
                            occurred_at, rental_id, earn_side, station_id, limit_date
                        )
                        VALUES (
                            :entryId, :uid, 'EARN', :tid, :amount, :amount, 0,
                            :occurredAt, :rentalId, :earnSide, :stationId, :limitDate
                        )
                        ON CONFLICT (rental_id, earn_side) WHERE entry_type = 'EARN' AND recheck_applied_no IS NULL
                        DO NOTHING
                        """)
                .param("entryId", entryId)
                .param("uid", userId)
                .param("tid", tenantId)
                .param("amount", amount)
                .param("occurredAt", Timestamp.from(occurredAt))
                .param("rentalId", rentalId)
                .param("earnSide", earnSide.name())
                .param("stationId", stationId)
                .param("limitDate", Date.valueOf(limitDate))
                .update();
        return inserted == 1;
    }

    @Override
    public boolean insertRecheckEarnLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int amount,
            Instant occurredAt,
            String rentalId,
            EarnSide earnSide,
            String stationId,
            LocalDate limitDate,
            long recheckAppliedNo) {
        int inserted = jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, entry_type, tenant_id, amount, earned_delta, migrated_delta,
                            occurred_at, rental_id, earn_side, station_id, limit_date, recheck_applied_no
                        )
                        VALUES (
                            :entryId, :uid, 'EARN', :tid, :amount, :amount, 0,
                            :occurredAt, :rentalId, :earnSide, :stationId, :limitDate, :recheckAppliedNo
                        )
                        ON CONFLICT (rental_id, earn_side, recheck_applied_no) WHERE recheck_applied_no IS NOT NULL
                        DO NOTHING
                        """)
                .param("entryId", entryId)
                .param("uid", userId)
                .param("tid", tenantId)
                .param("amount", amount)
                .param("occurredAt", Timestamp.from(occurredAt))
                .param("rentalId", rentalId)
                .param("earnSide", earnSide.name())
                .param("stationId", stationId)
                .param("limitDate", Date.valueOf(limitDate))
                .param("recheckAppliedNo", recheckAppliedNo)
                .update();
        return inserted == 1;
    }

    @Override
    public void applySupplementToRentalEarn(
            String rentalId, EarnSide earnSide, long appliedNo, int rejudgedAmount, int newPaid) {
        if (earnSide == EarnSide.RENT) {
            jdbc.sql("""
                            UPDATE rental_earn
                            SET rent_applied_no = :appliedNo,
                                rent_ai_amount = GREATEST(COALESCE(rent_ai_amount, 0), :rejudgedAmount),
                                rent_paid = :newPaid,
                                rent_zero_reason = NULL
                            WHERE rental_id = :rentalId
                            """)
                    .param("appliedNo", appliedNo)
                    .param("rejudgedAmount", rejudgedAmount)
                    .param("newPaid", newPaid)
                    .param("rentalId", rentalId)
                    .update();
        } else {
            jdbc.sql("""
                            UPDATE rental_earn
                            SET return_applied_no = :appliedNo,
                                return_ai_amount = GREATEST(COALESCE(return_ai_amount, 0), :rejudgedAmount),
                                return_paid = :newPaid,
                                return_zero_reason = NULL
                            WHERE rental_id = :rentalId
                            """)
                    .param("appliedNo", appliedNo)
                    .param("rejudgedAmount", rejudgedAmount)
                    .param("newPaid", newPaid)
                    .param("rentalId", rentalId)
                    .update();
        }
    }

    @Override
    public void markNotified(String rentalId) {
        jdbc.sql("UPDATE rental_earn SET is_notified = true WHERE rental_id = :rentalId AND NOT is_notified")
                .param("rentalId", rentalId)
                .update();
    }

    @Override
    public List<LedgerEntryRow> findMyLedgerEntries(
            String userId,
            @Nullable Instant fromInclusive,
            @Nullable Instant toExclusive,
            @Nullable LedgerEntryType entryType,
            @Nullable Instant cursorOccurredAt,
            @Nullable String cursorEntryId,
            int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT entry_id, entry_type, amount, occurred_at, tenant_id, station_id,
                       earn_side, rental_id, payment_id, migration_id, adjustment_id
                FROM mileage_ledger
                WHERE user_id = :uid
                """);
        if (fromInclusive != null) {
            sql.append(" AND occurred_at >= :fromTs");
        }
        if (toExclusive != null) {
            sql.append(" AND occurred_at < :toTs");
        }
        if (entryType != null) {
            sql.append(" AND entry_type = :entryType");
        }
        if (cursorOccurredAt != null && cursorEntryId != null) {
            sql.append(" AND (occurred_at < :curTs OR (occurred_at = :curTs AND entry_id < :curId))");
        }
        sql.append(" ORDER BY occurred_at DESC, entry_id DESC LIMIT :lim");

        JdbcClient.StatementSpec spec =
                jdbc.sql(sql.toString()).param("uid", userId).param("lim", limit);
        if (fromInclusive != null) {
            spec = spec.param("fromTs", Timestamp.from(fromInclusive));
        }
        if (toExclusive != null) {
            spec = spec.param("toTs", Timestamp.from(toExclusive));
        }
        if (entryType != null) {
            spec = spec.param("entryType", entryType.name());
        }
        if (cursorOccurredAt != null && cursorEntryId != null) {
            spec = spec.param("curTs", Timestamp.from(cursorOccurredAt)).param("curId", cursorEntryId);
        }
        return spec.query(EarnRepositoryImpl::mapLedgerEntryRow).list();
    }

    @Override
    public List<RentalEarnSummaryRow> findRentalEarns(String userId, String rentalId) {
        return jdbc.sql("""
                        SELECT earn_side,
                               SUM(amount) AS total_amount,
                               MIN(station_id) AS station_id,
                               MIN(occurred_at) AS first_occurred_at
                        FROM mileage_ledger
                        WHERE user_id = :uid
                          AND rental_id = :rentalId
                          AND entry_type = 'EARN'
                        GROUP BY earn_side
                        ORDER BY CASE WHEN earn_side = 'RENT' THEN 0 ELSE 1 END ASC
                        """)
                .param("uid", userId)
                .param("rentalId", rentalId)
                .query(EarnRepositoryImpl::mapRentalEarnSummary)
                .list();
    }

    @Override
    public List<TenantPolicyEffectRow> summarizeByTenant(
            Instant fromInclusive, Instant toExclusive, @Nullable String tenantId) {
        String sql = tenantId == null ? """
                  SELECT tenant_id,
                         COALESCE(SUM(CASE WHEN entry_type = 'EARN' THEN amount ELSE 0 END), 0) AS paid_total,
                         COALESCE(SUM(CASE
                             WHEN entry_type = 'USE' THEN -amount
                             WHEN entry_type = 'REFUND_RESTORE' THEN -amount
                             WHEN entry_type = 'EXPIRE' AND expire_cause = 'REFUND' THEN amount
                             ELSE 0
                         END), 0) AS used_total,
                         COUNT(DISTINCT rental_id) FILTER (WHERE entry_type = 'EARN' AND earn_side = 'RENT') AS rent_earn_count,
                         COUNT(DISTINCT rental_id) FILTER (WHERE entry_type = 'EARN' AND earn_side = 'RETURN') AS return_earn_count
                  FROM mileage_ledger
                  WHERE tenant_id IS NOT NULL
                    AND occurred_at >= :fromTs
                    AND occurred_at < :toTs
                    AND (entry_type IN ('EARN', 'USE', 'REFUND_RESTORE') OR (entry_type = 'EXPIRE' AND expire_cause = 'REFUND'))
                  GROUP BY tenant_id
                  ORDER BY tenant_id ASC
                  """ : """
                  SELECT tenant_id,
                         COALESCE(SUM(CASE WHEN entry_type = 'EARN' THEN amount ELSE 0 END), 0) AS paid_total,
                         COALESCE(SUM(CASE
                             WHEN entry_type = 'USE' THEN -amount
                             WHEN entry_type = 'REFUND_RESTORE' THEN -amount
                             WHEN entry_type = 'EXPIRE' AND expire_cause = 'REFUND' THEN amount
                             ELSE 0
                         END), 0) AS used_total,
                         COUNT(DISTINCT rental_id) FILTER (WHERE entry_type = 'EARN' AND earn_side = 'RENT') AS rent_earn_count,
                         COUNT(DISTINCT rental_id) FILTER (WHERE entry_type = 'EARN' AND earn_side = 'RETURN') AS return_earn_count
                  FROM mileage_ledger
                  WHERE tenant_id = :tid
                    AND occurred_at >= :fromTs
                    AND occurred_at < :toTs
                    AND (entry_type IN ('EARN', 'USE', 'REFUND_RESTORE') OR (entry_type = 'EXPIRE' AND expire_cause = 'REFUND'))
                  GROUP BY tenant_id
                  ORDER BY tenant_id ASC
                  """;
        JdbcClient.StatementSpec spec =
                jdbc.sql(sql).param("fromTs", Timestamp.from(fromInclusive)).param("toTs", Timestamp.from(toExclusive));
        if (tenantId != null) {
            spec = spec.param("tid", tenantId);
        }
        return spec.query(EarnRepositoryImpl::mapPolicyEffectRow).list();
    }

    private static @Nullable Timestamp toTs(@Nullable Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static @Nullable Date toDate(@Nullable LocalDate date) {
        return date == null ? null : Date.valueOf(date);
    }

    private static RentalEarnRow mapRentalEarnRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp firstTs = rs.getTimestamp("first_received_at");
        Date firstDate = rs.getDate("first_record_date");
        Timestamp corrTs = rs.getTimestamp("correction_received_at");
        Date corrDate = rs.getDate("correction_record_date");
        Timestamp retTs = rs.getTimestamp("returned_at");
        return new RentalEarnRow(
                rs.getString("rental_id"),
                rs.getString("tenant_id"),
                rs.getString("user_id"),
                rs.getString("status"),
                rs.getBoolean("is_waiting_budget"),
                rs.getBoolean("is_waiting_history"),
                rs.getTimestamp("received_at").toInstant(),
                firstTs == null ? null : firstTs.toInstant(),
                firstDate == null ? null : firstDate.toLocalDate(),
                corrTs == null ? null : corrTs.toInstant(),
                corrDate == null ? null : corrDate.toLocalDate(),
                rs.getBoolean("is_correction_applied"),
                rs.getString("end_reason"),
                rs.getBoolean("is_late_return"),
                rs.getTimestamp("ride_started_at").toInstant(),
                rs.getString("rent_station_id"),
                retTs == null ? null : retTs.toInstant(),
                rs.getString("return_station_id"),
                rs.getString("skip_reason"),
                (Long) rs.getObject("rent_applied_no"),
                (Integer) rs.getObject("rent_ai_amount"),
                (Integer) rs.getObject("rent_paid"),
                rs.getString("rent_zero_reason"),
                (Long) rs.getObject("return_applied_no"),
                (Integer) rs.getObject("return_ai_amount"),
                (Integer) rs.getObject("return_paid"),
                rs.getString("return_zero_reason"),
                rs.getBoolean("is_notified"));
    }

    private static MileageAccountRow mapAccountRow(ResultSet rs, int rowNum) throws SQLException {
        return new MileageAccountRow(
                rs.getString("user_id"),
                rs.getLong("earned_balance"),
                rs.getLong("migrated_balance"),
                rs.getLong("held_earned"),
                rs.getLong("held_migrated"),
                rs.getBoolean("is_withdrawn"));
    }

    private static LedgerEntryRow mapLedgerEntryRow(ResultSet rs, int rowNum) throws SQLException {
        String earnSideText = rs.getString("earn_side");
        return new LedgerEntryRow(
                rs.getString("entry_id"),
                LedgerEntryType.valueOf(rs.getString("entry_type")),
                rs.getInt("amount"),
                rs.getTimestamp("occurred_at").toInstant(),
                rs.getString("tenant_id"),
                rs.getString("station_id"),
                earnSideText == null ? null : EarnSide.valueOf(earnSideText),
                rs.getString("rental_id"),
                rs.getString("payment_id"),
                rs.getString("migration_id"),
                rs.getString("adjustment_id"));
    }

    private static RentalEarnSummaryRow mapRentalEarnSummary(ResultSet rs, int rowNum) throws SQLException {
        return new RentalEarnSummaryRow(
                EarnSide.valueOf(rs.getString("earn_side")),
                rs.getInt("total_amount"),
                rs.getString("station_id"),
                rs.getTimestamp("first_occurred_at").toInstant());
    }

    private static TenantPolicyEffectRow mapPolicyEffectRow(ResultSet rs, int rowNum) throws SQLException {
        return new TenantPolicyEffectRow(
                rs.getString("tenant_id"),
                rs.getLong("paid_total"),
                rs.getLong("used_total"),
                rs.getInt("rent_earn_count"),
                rs.getInt("return_earn_count"));
    }
}
