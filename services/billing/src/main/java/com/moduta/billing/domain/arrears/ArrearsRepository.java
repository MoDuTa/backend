package com.moduta.billing.domain.arrears;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 미납. 회원 행을 잡은 뒤에만 바꾼다. */
public interface ArrearsRepository extends Repository<Arrears, String>, ArrearsRepositoryCustom {

    /** 회원의 전국 미납 합계(원). 지자체를 가리지 않는다. */
    @Query("SELECT COALESCE(SUM(a.amount), 0) FROM Arrears a WHERE a.userId = :userId AND a.status = UNPAID")
    long sumUnpaidAmount(String userId);

    /** 회원의 미납 합계를 미납이 있는 지자체마다 낸다. */
    @Query("""
            SELECT new com.moduta.billing.domain.arrears.TenantUnpaidTotal(a.tenantId, SUM(a.amount), COUNT(a))
            FROM Arrears a WHERE a.userId = :userId AND a.status = UNPAID
            GROUP BY a.tenantId ORDER BY a.tenantId
            """)
    List<TenantUnpaidTotal> sumUnpaidByTenant(String userId);

    /** 지자체의 현재 미수금 */
    @Query("""
            SELECT new com.moduta.billing.domain.arrears.UnpaidTotal(COALESCE(SUM(a.amount), 0), COUNT(a))
            FROM Arrears a WHERE a.tenantId = :tenantId AND a.status = UNPAID
            """)
    UnpaidTotal sumUnpaidOfTenant(String tenantId);

    /** 고른 것 가운데 한 지자체의 본인 미납을 오래된 것부터 읽는다. 납부·취소됐거나 남의 것이면 빠지므로 개수로 가린다. */
    @Query("""
            SELECT a FROM Arrears a
            WHERE a.userId = :userId AND a.tenantId = :tenantId AND a.status = UNPAID AND a.arrearsId IN :arrearsIds
            ORDER BY a.occurredAt, a.arrearsId
            """)
    List<Arrears> findUnpaidIn(String userId, String tenantId, Collection<String> arrearsIds);

    /** 한 지자체의 본인 미납 전체를 오래된 것부터 읽는다. */
    @Query("""
            SELECT a FROM Arrears a WHERE a.userId = :userId AND a.tenantId = :tenantId AND a.status = UNPAID
            ORDER BY a.occurredAt, a.arrearsId
            """)
    List<Arrears> findUnpaid(String userId, String tenantId);

    /** 0원으로 처음 확정된 대여면 비어 있다. */
    Optional<Arrears> findByRentalId(String rentalId);

    boolean existsByUserIdAndTenantId(String userId, String tenantId);
}
