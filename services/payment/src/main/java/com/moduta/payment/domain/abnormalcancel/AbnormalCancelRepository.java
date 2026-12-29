package com.moduta.payment.domain.abnormalcancel;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

/** 이상 취소. 번호를 직접 정하는 엔티티라 {@code save}는 열지 않는다. */
public interface AbnormalCancelRepository extends Repository<AbnormalCancel, String>, AbnormalCancelRepositoryCustom {

    /** 확인할 시각이 된, 결과를 모르는 이상 취소. 모든 지자체에서 번갈아 고른다(D-PAY-13). */
    @NativeQuery("""
            SELECT a.*
            FROM abnormal_cancel a
            JOIN (SELECT payment_id,
                         row_number() OVER (PARTITION BY tenant_id ORDER BY next_check_at, payment_id) AS turn
                  FROM abnormal_cancel
                  WHERE result = 'PENDING' AND next_check_at <= :now) due ON due.payment_id = a.payment_id
            ORDER BY due.turn, a.next_check_at, a.payment_id
            LIMIT :limit
            """)
    List<AbnormalCancel> findDueChecks(OffsetDateTime now, int limit);
}
