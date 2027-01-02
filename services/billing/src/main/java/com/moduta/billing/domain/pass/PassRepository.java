package com.moduta.billing.domain.pass;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 이용권 */
public interface PassRepository extends Repository<Pass, String>, PassRepositoryCustom {

    Optional<Pass> findById(String passId);

    /** 회원 행을 잡으려고 주인만 먼저 읽는다. 상태는 잡은 뒤에 읽는다. */
    @Query(
            "SELECT new com.moduta.billing.domain.pass.PassOwner(p.userId, p.tenantId) FROM Pass p WHERE p.passId = :passId")
    Optional<PassOwner> findOwner(String passId);

    boolean existsByUserIdAndTenantIdAndIssueType(String userId, String tenantId, PassIssueType issueType);

    /** 전국의 만료 전 발급 이용권 수. 환불 중인 이용권은 세지 않는다. */
    @Query("""
            SELECT COUNT(p) FROM Pass p
            WHERE p.userId = :userId AND p.status = ISSUED AND (p.expiresAt IS NULL OR p.expiresAt > :now)
            """)
    int countUnexpired(String userId, OffsetDateTime now);

    /**
     * 그 지자체에서 대여에 쓸 이용권, 없으면 못 쓰는 사유가 될 이용권. 만료 전 발급, 환불 중, 만료 순서로 하나만 고른다(D-BIL-59).
     *
     * <p>만료 전 발급이 여러 장이면(D-BIL-01) 먼저 만료될 것을 쓰고, 모두 사용 전이면 먼저 발급한 것을 쓴다.
     *
     * <p>환불·소멸된 이용권만 있으면 비어 있다.
     */
    @NativeQuery("""
            SELECT * FROM pass
            WHERE user_id = :userId AND tenant_id = :tenantId AND status IN ('ISSUED', 'REFUNDING')
            ORDER BY CASE WHEN status = 'REFUNDING' THEN 1
                          WHEN expires_at IS NULL OR expires_at > :now THEN 0
                          ELSE 2 END,
                     CASE WHEN expires_at > :now THEN expires_at END,
                     CASE WHEN expires_at IS NULL THEN issued_at END,
                     issued_at DESC, pass_id
            LIMIT 1
            """)
    Optional<Pass> findForRental(String userId, String tenantId, OffsetDateTime now);

    /** 만료 전 발급과 환불 중 이용권. 지자체마다 많아야 몇 장이라 한 번에 읽는다. 지자체를 정하지 않으면 전국이다. */
    @NativeQuery("""
            SELECT * FROM pass
            WHERE user_id = :userId AND (CAST(:tenantId AS varchar) IS NULL OR tenant_id = :tenantId)
              AND (status = 'REFUNDING' OR (status = 'ISSUED' AND (expires_at IS NULL OR expires_at > :now)))
            """)
    List<Pass> findHeld(String userId, @Nullable String tenantId, OffsetDateTime now);
}
