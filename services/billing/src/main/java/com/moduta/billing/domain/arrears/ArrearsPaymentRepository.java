package com.moduta.billing.domain.arrears;

import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 미납 결제 요청과 그 항목. 새 요청은 회원 행을 잡은 뒤에만 넣는다(ERD 3.12). */
public interface ArrearsPaymentRepository extends Repository<ArrearsPayment, String>, ArrearsPaymentRepositoryCustom {

    Optional<ArrearsPayment> findById(String requestId);

    /** 결제 번호 하나에 요청은 하나다. */
    Optional<ArrearsPayment> findByPaymentId(String paymentId);

    /** 그 고유값으로 만들었거나 안내받은 요청(F-BIL-06 A1). 회원 행을 잡으면 하나뿐이다. */
    @NativeQuery("""
            SELECT * FROM arrears_payment
            WHERE user_id = :userId
              AND (request_key = :requestKey
                   OR request_id = (SELECT request_id FROM arrears_payment_key
                                    WHERE user_id = :userId AND request_key = :requestKey))
            """)
    Optional<ArrearsPayment> findByRequestKey(String userId, String requestKey);

    /** 결제 결과를 반영하는 동안 '확인 중' 안내 표시가 바뀌지 않게 잡는다. 회원 행을 먼저 잡는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM ArrearsPayment p WHERE p.requestId = :requestId")
    Optional<ArrearsPayment> findByIdForUpdate(String requestId);

    /** 회원 행을 잡으려고 주인만 먼저 읽는다. */
    @Query("SELECT p.userId FROM ArrearsPayment p WHERE p.requestId = :requestId")
    Optional<String> findUserId(String requestId);

    /** 담은 미납을 payment에 준 순서대로 읽는다. 요청을 만든 뒤 바뀌지 않는다. */
    @Query("SELECT i FROM ArrearsPaymentItem i WHERE i.requestId = :requestId ORDER BY i.itemSeq")
    List<ArrearsPaymentItem> findItems(String requestId);

    /**
     * payment에 다시 확인할 때가 된 것을 지자체별로 번갈아 고른다(D-BIL-25). 한 지자체에 몰려도 다른 지자체가 밀리지 않는다.
     *
     * @param limitPerTenant 한 지자체에서 고를 최대 건수
     */
    @NativeQuery("""
            SELECT p.* FROM arrears_payment p
            JOIN (SELECT request_id,
                         row_number() OVER (PARTITION BY tenant_id ORDER BY next_check_at, request_id) AS turn
                  FROM arrears_payment
                  WHERE status = 'CHECKING' AND next_check_at <= :now) due
              ON due.request_id = p.request_id
            WHERE due.turn <= :limitPerTenant
            ORDER BY due.turn, p.next_check_at, p.request_id
            """)
    List<ArrearsPayment> findDueChecks(OffsetDateTime now, int limitPerTenant);
}
