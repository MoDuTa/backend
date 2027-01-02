package com.moduta.billing.domain.charge;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 차액 환불 시도(ERD 3.15). */
public interface DiffRefundRepository extends Repository<DiffRefund, String>, DiffRefundRepositoryCustom {

    Optional<DiffRefund> findById(String refundReasonId);

    /** 정정 하나의 지금 시도. 순번이 가장 큰 시도다. */
    @Query("""
            SELECT r FROM DiffRefund r WHERE r.rentalId = :rentalId AND r.revision = :revision
            ORDER BY r.attemptSeq DESC LIMIT 1
            """)
    Optional<DiffRefund> findCurrent(String rentalId, long revision);

    /** 회원 행을 잡으려고 주인만 먼저 읽는다. */
    @Query("""
            SELECT c.userId FROM DiffRefund r JOIN RentalCharge c ON c.rentalId = r.rentalId
            WHERE r.refundReasonId = :refundReasonId
            """)
    Optional<String> findUserId(String refundReasonId);

    /**
     * 요청하거나 확인할 때가 된 시도를 지자체별로 번갈아 고른다(D-BIL-25). 한 지자체에 몰려도 다른 지자체가 밀리지 않는다.
     *
     * @param limitPerTenant 한 지자체에서 고를 최대 건수
     */
    @NativeQuery("""
            SELECT r.* FROM diff_refund r
            JOIN (SELECT refund_reason_id,
                         row_number() OVER (PARTITION BY tenant_id ORDER BY next_check_at, refund_reason_id) AS turn
                  FROM diff_refund
                  WHERE status IN ('WAITING', 'REQUESTED') AND next_check_at <= :now) due
              ON due.refund_reason_id = r.refund_reason_id
            WHERE due.turn <= :limitPerTenant
            ORDER BY due.turn, r.next_check_at, r.refund_reason_id
            """)
    List<DiffRefund> findDueChecks(OffsetDateTime now, int limitPerTenant);
}
