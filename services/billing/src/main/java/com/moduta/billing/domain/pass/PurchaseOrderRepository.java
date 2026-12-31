package com.moduta.billing.domain.pass;

import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 구매 주문. 새 주문은 회원 행을 잡은 뒤에만 넣는다(ERD 3.4). */
public interface PurchaseOrderRepository extends Repository<PurchaseOrder, String>, PurchaseOrderRepositoryCustom {

    Optional<PurchaseOrder> findById(String orderId);

    /** 주문과 이용권을 한 번에 읽는다. 따로 읽으면 그사이 결제가 끝났을 때 결제 대기인 주문에 이용권이 붙는다. */
    @Query("""
            SELECT new com.moduta.billing.domain.pass.OrderWithPass(o, p.passId)
            FROM PurchaseOrder o LEFT JOIN Pass p ON p.orderId = o.orderId
            WHERE o.orderId = :orderId
            """)
    Optional<OrderWithPass> findWithPass(String orderId);

    /** {@link #findWithPass}와 같다. 결제 번호 하나에 주문은 하나다. */
    @Query("""
            SELECT new com.moduta.billing.domain.pass.OrderWithPass(o, p.passId)
            FROM PurchaseOrder o LEFT JOIN Pass p ON p.orderId = o.orderId
            WHERE o.paymentId = :paymentId
            """)
    Optional<OrderWithPass> findWithPassByPaymentId(String paymentId);

    /** 결제 결과를 반영하는 동안 '확인 중' 안내 표시가 바뀌지 않게 잡는다. 회원 행을 먼저 잡는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM PurchaseOrder o WHERE o.orderId = :orderId")
    Optional<PurchaseOrder> findByIdForUpdate(String orderId);

    Optional<PurchaseOrder> findByUserIdAndRequestKey(String userId, String requestKey);

    /** 회원 행을 잡으려고 주인만 먼저 읽는다. */
    @Query("SELECT o.userId FROM PurchaseOrder o WHERE o.orderId = :orderId")
    Optional<String> findUserId(String orderId);

    @Query("""
            SELECT o.orderId FROM PurchaseOrder o
            WHERE o.userId = :userId AND o.tenantId = :tenantId AND o.status = PENDING
            """)
    Optional<String> findPendingOrderId(String userId, String tenantId);

    /**
     * payment에 다시 확인할 때가 된 것을 지자체별로 번갈아 고른다(D-BIL-25). 한 지자체에 몰려도 다른 지자체가 밀리지 않는다.
     *
     * @param limitPerTenant 한 지자체에서 고를 최대 건수
     */
    @NativeQuery("""
            SELECT o.* FROM purchase_order o
            JOIN (SELECT order_id,
                         row_number() OVER (PARTITION BY tenant_id ORDER BY next_check_at, order_id) AS turn
                  FROM purchase_order
                  WHERE status = 'PENDING' AND next_check_at <= :now) due
              ON due.order_id = o.order_id
            WHERE due.turn <= :limitPerTenant
            ORDER BY due.turn, o.next_check_at, o.order_id
            """)
    List<PurchaseOrder> findDueChecks(OffsetDateTime now, int limitPerTenant);
}
