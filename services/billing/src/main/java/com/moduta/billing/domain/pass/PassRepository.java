package com.moduta.billing.domain.pass;

import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

/** 이용권 */
public interface PassRepository extends Repository<Pass, String> {

    Optional<Pass> findById(String passId);

    /**
     * 그 지자체에서 대여에 쓸 이용권, 없으면 못 쓰는 사유가 될 이용권. 만료 전 발급, 환불 중, 만료 순서로 하나만 고른다(D-BIL-59).
     *
     * <p>환불·소멸된 이용권만 있으면 비어 있다.
     */
    @NativeQuery("""
            SELECT * FROM pass
            WHERE user_id = :userId AND tenant_id = :tenantId AND status IN ('ISSUED', 'REFUNDING')
            ORDER BY CASE WHEN status = 'REFUNDING' THEN 1
                          WHEN expires_at IS NULL OR expires_at > :now THEN 0
                          ELSE 2 END,
                     issued_at DESC, pass_id
            LIMIT 1
            """)
    Optional<Pass> findForRental(String userId, String tenantId, OffsetDateTime now);
}
