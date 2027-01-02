package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 중앙 이용 내역(ERD 3.40). 번호 앞자리가 지자체 번호라 번호만으로 지자체가 정해진다. */
@Repository
@RequiredArgsConstructor
public class RideHistoryRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /**
     * 대여 종료를 넣는다. 이미 종료를 받은 대여면 0이다.
     *
     * <p>요금 확정이 먼저 왔으면 그때 받은 종료 사유, 종료 시각, 반납 대여소가 더 새로운 값이라 그대로 둔다(F-RNT-34 E2).
     *
     * @param unlinkedAt 탈퇴가 확정된 회원이면 연결을 끊은 시각. 이때는 회원 번호를 저장하지 않는다(D-RNT-206)
     */
    public int saveEndedIfNew(EndedRide ride, @Nullable OffsetDateTime unlinkedAt) {
        return jdbc.sql("""
                INSERT INTO ride_history
                    (ride_id, tenant_id, user_id, bike_no, started_at, due_at, ended_at, rent_station_id,
                     return_station_id, end_reason, is_end_received, unlinked_at)
                VALUES (:rideId, :tenantId, :userId, :bikeNo, :startedAt, :dueAt, :endedAt, :rentStationId,
                        :returnStationId, :endReason, true, :unlinkedAt)
                ON CONFLICT (ride_id) DO UPDATE
                SET user_id = EXCLUDED.user_id, bike_no = EXCLUDED.bike_no, started_at = EXCLUDED.started_at,
                    due_at = EXCLUDED.due_at, rent_station_id = EXCLUDED.rent_station_id,
                    ended_at = CASE WHEN ride_history.fee_revision IS NULL
                                    THEN EXCLUDED.ended_at ELSE ride_history.ended_at END,
                    return_station_id = CASE WHEN ride_history.fee_revision IS NULL
                                             THEN EXCLUDED.return_station_id ELSE ride_history.return_station_id END,
                    end_reason = CASE WHEN ride_history.fee_revision IS NULL
                                      THEN EXCLUDED.end_reason ELSE ride_history.end_reason END,
                    is_end_received = true, unlinked_at = EXCLUDED.unlinked_at
                WHERE NOT ride_history.is_end_received
                """)
                .param("rideId", ride.getRideId())
                .param("tenantId", ride.getTenantId())
                .param("userId", unlinkedAt == null ? ride.getUserId() : null)
                .param("bikeNo", ride.getBikeNo())
                .param("startedAt", ride.getStartedAt())
                .param("dueAt", ride.getDueAt())
                .param("endedAt", ride.getEndedAt())
                .param("rentStationId", ride.getRentStationId())
                .param("returnStationId", ride.getReturnStationId())
                .param("endReason", ride.getEndReason().name())
                .param("unlinkedAt", unlinkedAt)
                .update();
    }

    /** 더 큰 차수의 요금과 종료 내용으로 바꾼다. 대여 종료가 아직 오지 않았으면 요금만 든 행을 넣는다. 회원 번호는 건드리지 않는다. */
    public int saveFeeIfNewer(RideFee fee) {
        return jdbc.sql("""
                INSERT INTO ride_history
                    (ride_id, tenant_id, ended_at, return_station_id, end_reason, fee_revision, fee_amount)
                VALUES (:rideId, :tenantId, :endedAt, :returnStationId, :endReason, :feeRevision, :amount)
                ON CONFLICT (ride_id) DO UPDATE
                SET ended_at = EXCLUDED.ended_at, return_station_id = EXCLUDED.return_station_id,
                    end_reason = EXCLUDED.end_reason, fee_revision = EXCLUDED.fee_revision,
                    fee_amount = EXCLUDED.fee_amount
                WHERE ride_history.fee_revision IS NULL OR ride_history.fee_revision < EXCLUDED.fee_revision
                """)
                .param("rideId", fee.getRideId())
                .param("tenantId", fee.getTenantId())
                .param("endedAt", fee.getEndedAt())
                .param("returnStationId", fee.getReturnStationId())
                .param("endReason", fee.getEndReason().name())
                .param("feeRevision", fee.getFeeRevision())
                .param("amount", fee.getAmount())
                .update();
    }

    /** 옮겨 온 과거 대여를 넣는다. 이미 있는 이력 번호면 0이다. */
    public int insertMigratedIfAbsent(MigratedRide ride) {
        return jdbc.sql("""
                INSERT INTO ride_history
                    (ride_id, tenant_id, user_id, bike_no, started_at, ended_at, rent_station_id,
                     return_station_id, end_reason, fee_amount, legacy_fee_unit, is_end_received)
                VALUES (:rideId, :tenantId, :userId, :bikeNo, :startedAt, :endedAt, :rentStationId,
                        :returnStationId, :endReason, :legacyFee, :legacyFeeUnit, true)
                ON CONFLICT (ride_id) DO NOTHING
                """)
                .param("rideId", ride.getHistoryId())
                .param("tenantId", ride.getTenantId())
                .param("userId", ride.getUserId())
                .param("bikeNo", ride.getBikeNo())
                .param("startedAt", ride.getStartedAt())
                .param("endedAt", ride.getEndedAt())
                .param("rentStationId", ride.getRentStationId())
                .param("returnStationId", ride.getReturnStationId())
                .param("endReason", ride.getEndReason().name())
                .param("legacyFee", ride.getLegacyFee())
                .param("legacyFeeUnit", ride.getLegacyFeeUnit())
                .update();
    }

    /**
     * 철거 전에 넘겨받은 상세를 이용 내역에 합친다(ERD 3.40).
     *
     * <p>이미 받은 더 큰 차수의 요금과 종료 내용은 그대로 둔다. 한 번 끊은 회원 연결은 다시 잇지 않고, 보존 만료 시각은 늘리지 않는다.
     *
     * @param rides 번호가 겹치지 않는 한 지자체의 상세. 회원 번호가 없으면 연결을 끊고 {@code savedAt}을 끊은 시각으로 남긴다
     */
    public List<PreservedRow> preserve(String tenantId, List<PreservedRide> rides, OffsetDateTime savedAt) {
        String details = json.writeValueAsString(rides);
        // 두 묶음에 같은 번호가 있어도 서로 기다리지 않게 번호 순서로 넣는다. 새로 넣은 행은 xmax가 0이다
        List<PreservedRow> saved = jdbc.sql("""
                INSERT INTO ride_history AS h
                    (ride_id, tenant_id, user_id, bike_no, started_at, due_at, ended_at, rent_station_id,
                     return_station_id, rent_station_name, return_station_name, end_reason, is_late_return,
                     fee_revision, fee_amount, legacy_fee_unit, is_end_received, is_detail_preserved, retention_until,
                     unlinked_at)
                SELECT "rideId", :tenantId, "userId", "bikeNo", "startedAt", "dueAt", "endedAt", "rentStationId",
                       "returnStationId", "rentStationName", "returnStationName", "endReason", "lateReturn",
                       nullif("feeRevision", 0), "feeAmount", "legacyFeeUnit", true, true, "retainUntil",
                       CASE WHEN "userId" IS NULL THEN CAST(:savedAt AS timestamptz) END
                FROM jsonb_to_recordset(CAST(:details AS jsonb)) AS r(
                    "rideId" varchar, "userId" varchar, "bikeNo" varchar, "startedAt" timestamptz,
                    "dueAt" timestamptz, "endedAt" timestamptz, "rentStationId" varchar, "returnStationId" varchar,
                    "rentStationName" text, "returnStationName" text, "endReason" varchar, "lateReturn" boolean,
                    "feeRevision" integer, "feeAmount" integer, "legacyFeeUnit" varchar, "retainUntil" timestamptz)
                ORDER BY "rideId"
                ON CONFLICT (ride_id) DO UPDATE
                SET user_id = CASE WHEN h.unlinked_at IS NULL AND EXCLUDED.user_id IS NOT NULL
                                   THEN coalesce(h.user_id, EXCLUDED.user_id) END,
                    unlinked_at = coalesce(h.unlinked_at, EXCLUDED.unlinked_at),
                    bike_no = coalesce(h.bike_no, EXCLUDED.bike_no),
                    started_at = coalesce(h.started_at, EXCLUDED.started_at),
                    due_at = coalesce(h.due_at, EXCLUDED.due_at),
                    rent_station_id = coalesce(h.rent_station_id, EXCLUDED.rent_station_id),
                    rent_station_name = coalesce(EXCLUDED.rent_station_name, h.rent_station_name),
                    ended_at = CASE WHEN coalesce(h.fee_revision, 0) < coalesce(EXCLUDED.fee_revision, 0)
                                    THEN EXCLUDED.ended_at ELSE h.ended_at END,
                    end_reason = CASE WHEN coalesce(h.fee_revision, 0) < coalesce(EXCLUDED.fee_revision, 0)
                                      THEN EXCLUDED.end_reason ELSE h.end_reason END,
                    return_station_id = CASE WHEN coalesce(h.fee_revision, 0) < coalesce(EXCLUDED.fee_revision, 0)
                                             THEN EXCLUDED.return_station_id ELSE h.return_station_id END,
                    return_station_name = CASE WHEN coalesce(h.fee_revision, 0) <= coalesce(EXCLUDED.fee_revision, 0)
                                               THEN coalesce(EXCLUDED.return_station_name, h.return_station_name)
                                               ELSE coalesce(h.return_station_name, EXCLUDED.return_station_name) END,
                    is_late_return = CASE WHEN coalesce(h.fee_revision, 0) <= coalesce(EXCLUDED.fee_revision, 0)
                                          THEN EXCLUDED.is_late_return
                                          ELSE coalesce(h.is_late_return, EXCLUDED.is_late_return) END,
                    fee_amount = CASE WHEN coalesce(h.fee_revision, 0) < coalesce(EXCLUDED.fee_revision, 0)
                                      THEN EXCLUDED.fee_amount ELSE coalesce(h.fee_amount, EXCLUDED.fee_amount) END,
                    fee_revision = GREATEST(h.fee_revision, EXCLUDED.fee_revision),
                    legacy_fee_unit = coalesce(h.legacy_fee_unit, EXCLUDED.legacy_fee_unit),
                    is_end_received = true, is_detail_preserved = true,
                    retention_until = LEAST(h.retention_until, EXCLUDED.retention_until)
                RETURNING h.ride_id, h.xmax = 0 AS is_created, h.unlinked_at IS NOT NULL AS is_unlinked
                """)
                .param("tenantId", tenantId)
                .param("savedAt", savedAt)
                .param("details", details)
                .query((rs, row) -> new PreservedRow(
                        rs.getString("ride_id"), rs.getBoolean("is_created"), rs.getBoolean("is_unlinked")))
                .list();
        preserveFees(details);
        preserveReports(details);
        return saved;
    }

    private void preserveFees(String details) {
        jdbc.sql("""
                INSERT INTO ride_fee_history AS h
                    (ride_id, revision, amount, end_reason, ended_at, correction_cause, confirmed_at, billing_result)
                SELECT r."rideId", f.revision, f.amount, f."endReason", f."endedAt", f."correctionCause",
                       f."confirmedAt", f."billingResult"
                FROM jsonb_to_recordset(CAST(:details AS jsonb)) AS r("rideId" varchar, fees jsonb)
                CROSS JOIN LATERAL jsonb_to_recordset(r.fees) AS f(
                    revision integer, amount integer, "endReason" varchar, "endedAt" timestamptz,
                    "correctionCause" varchar, "confirmedAt" timestamptz, "billingResult" varchar)
                ORDER BY r."rideId", f.revision
                ON CONFLICT (ride_id, revision) DO UPDATE
                SET amount = EXCLUDED.amount, end_reason = EXCLUDED.end_reason, ended_at = EXCLUDED.ended_at,
                    correction_cause = EXCLUDED.correction_cause, confirmed_at = EXCLUDED.confirmed_at,
                    billing_result = coalesce(EXCLUDED.billing_result, h.billing_result)
                """).param("details", details).update();
    }

    /** 이미 받은 처리 결과는 늦게 온 처리 전 상태로 되돌리지 않는다. */
    private void preserveReports(String details) {
        jdbc.sql("""
                INSERT INTO ride_report_history AS h
                    (ride_id, report_id, report_type, reported_at, status, resolution, resolved_at)
                SELECT r."rideId", p."reportId", p."reportType", p."reportedAt", p.status, p.resolution, p."resolvedAt"
                FROM jsonb_to_recordset(CAST(:details AS jsonb)) AS r("rideId" varchar, reports jsonb)
                CROSS JOIN LATERAL jsonb_to_recordset(r.reports) AS p(
                    "reportId" varchar, "reportType" varchar, "reportedAt" timestamptz, status varchar,
                    resolution varchar, "resolvedAt" timestamptz)
                ORDER BY r."rideId", p."reportId"
                ON CONFLICT (ride_id, report_id) DO UPDATE
                SET status = EXCLUDED.status, resolution = EXCLUDED.resolution, resolved_at = EXCLUDED.resolved_at
                WHERE h.resolved_at IS NULL OR EXCLUDED.resolved_at >= h.resolved_at
                """).param("details", details).update();
    }

    /** 탈퇴가 확정된 회원의 모든 지자체 이용 내역에서 회원 번호를 지운다. 대여와 요금은 보존 기간까지 남는다. */
    public int unlink(String userId, OffsetDateTime unlinkedAt) {
        // 회원 번호는 대여 종료를 받은 행에만 있다. 색인(ix_ride_user)을 쓰게 조건을 함께 적는다
        return jdbc.sql("""
                UPDATE ride_history SET user_id = NULL, unlinked_at = :unlinkedAt
                WHERE user_id = :userId AND is_end_received
                """)
                .param("userId", userId)
                .param("unlinkedAt", unlinkedAt)
                .update();
    }
}
