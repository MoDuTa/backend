package com.moduta.billing.domain.pass;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

/** 이용권 환불 */
public interface PassRefundRepository extends Repository<PassRefund, String> {

    /** 이용권마다 가장 최근에 신청한 환불. 본인 환불만 찾는다. */
    @NativeQuery("""
            SELECT DISTINCT ON (pass_id) * FROM pass_refund
            WHERE user_id = :userId AND pass_id IN (:passIds)
            ORDER BY pass_id, requested_at DESC, refund_attempt_id DESC
            """)
    List<PassRefund> findLatest(String userId, Collection<String> passIds);
}
