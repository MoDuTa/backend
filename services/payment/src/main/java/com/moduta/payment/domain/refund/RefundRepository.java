package com.moduta.payment.domain.refund;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

/**
 * 환불. 번호를 직접 정하는 엔티티라 {@code save}는 열지 않는다.
 *
 * <p>환불 번호와 환불 사유 번호는 지자체를 통틀어 하나뿐이다. 요청에 지자체 번호가 없는 조회에는 지자체를 넣지 않는다.
 */
public interface RefundRepository extends Repository<Refund, String>, RefundRepositoryCustom {

    Optional<Refund> findByRefundReasonId(String refundReasonId);

    Optional<Refund> findByRefundId(String refundId);

    /** 시민 본인의 결제에 붙은 환불. 접수 시각의 최신순 */
    List<Refund> findByUserIdAndPaymentIdInOrderByAcceptedAtDescRefundIdDesc(
            String userId, Collection<String> paymentIds);

    /** 확인할 시각이 된 처리 중 환불. 모든 지자체에서 번갈아 고른다(D-PAY-13). */
    @NativeQuery("""
            SELECT r.*
            FROM refund r
            JOIN (SELECT refund_id,
                         row_number() OVER (PARTITION BY tenant_id ORDER BY next_check_at, refund_id) AS turn
                  FROM refund
                  WHERE status = 'PROCESSING' AND next_check_at <= :now) due ON due.refund_id = r.refund_id
            ORDER BY due.turn, r.next_check_at, r.refund_id
            LIMIT :limit
            """)
    List<Refund> findDueChecks(OffsetDateTime now, int limit);
}
