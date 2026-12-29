package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 중앙 이용 내역(ERD 3.40). 번호 앞자리가 지자체 번호라 번호만으로 지자체가 정해진다. */
@Repository
@RequiredArgsConstructor
public class RideHistoryRepository {

    private final JdbcClient jdbc;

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
