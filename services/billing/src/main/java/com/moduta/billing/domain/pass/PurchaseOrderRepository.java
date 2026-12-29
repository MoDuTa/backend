package com.moduta.billing.domain.pass;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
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
}
