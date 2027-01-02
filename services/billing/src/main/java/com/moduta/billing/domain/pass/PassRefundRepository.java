package com.moduta.billing.domain.pass;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 이용권 환불 */
public interface PassRefundRepository extends Repository<PassRefund, String>, PassRefundRepositoryCustom {

    Optional<PassRefund> findById(String refundAttemptId);

    Optional<PassRefund> findByUserIdAndRequestKey(String userId, String requestKey);

    /** 회원 행을 잡으려고 주인만 먼저 읽는다. */
    @Query("SELECT r.userId FROM PassRefund r WHERE r.refundAttemptId = :refundAttemptId")
    Optional<String> findUserId(String refundAttemptId);

    /** 이용권마다 가장 최근에 신청한 환불. 본인 환불만 찾는다. */
    @NativeQuery("""
            SELECT DISTINCT ON (pass_id) * FROM pass_refund
            WHERE user_id = :userId AND pass_id IN (:passIds)
            ORDER BY pass_id, requested_at DESC, refund_attempt_id DESC
            """)
    List<PassRefund> findLatest(String userId, Collection<String> passIds);

    /**
     * 확인할 때가 된 환불을 지자체별로 번갈아 고른다(D-BIL-25). 한 지자체에 몰려도 다른 지자체가 밀리지 않는다.
     *
     * @param limitPerTenant 한 지자체에서 고를 최대 건수
     */
    @NativeQuery("""
            SELECT r.* FROM pass_refund r
            JOIN (SELECT refund_attempt_id,
                         row_number() OVER (PARTITION BY tenant_id ORDER BY next_check_at, refund_attempt_id) AS turn
                  FROM pass_refund
                  WHERE status = 'CHECKING' AND next_check_at <= :now) due
              ON due.refund_attempt_id = r.refund_attempt_id
            WHERE due.turn <= :limitPerTenant
            ORDER BY due.turn, r.next_check_at, r.refund_attempt_id
            """)
    List<PassRefund> findDueChecks(OffsetDateTime now, int limitPerTenant);
}
