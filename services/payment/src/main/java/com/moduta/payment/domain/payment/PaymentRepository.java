package com.moduta.payment.domain.payment;

import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * 결제. 번호를 직접 정하는 엔티티라 {@code save}는 열지 않는다.
 *
 * <p>회원 번호로 찾는 조회에는 지자체를 넣지 않는다. 시민은 소속 지자체가 없고 여러 지자체에서 결제하므로 본인인지로만 거른다(R-PAY-05).
 */
public interface PaymentRepository extends Repository<Payment, String>, PaymentRepositoryCustom {

    /** 같은 원 업무의 결제. 원 업무 번호는 지자체를 통틀어 하나뿐이라 지자체와 회원은 찾은 다음에 비교한다. */
    Optional<Payment> findBySourceTypeAndSourceId(SourceType sourceType, String sourceId);

    /** 본인 결제가 아니면 없는 것으로 본다. */
    Optional<Payment> findByPaymentIdAndUserId(String paymentId, String userId);

    List<Payment> findByUserIdAndPaymentIdIn(String userId, Collection<String> paymentIds);

    /** billing의 환불 요청용. 요청에 지자체 번호가 없고 결제 번호는 지자체를 통틀어 하나뿐이다(API-PAY-08). */
    Optional<Payment> findByPaymentId(String paymentId);

    Optional<Payment> findByPaymentIdAndTenantId(String paymentId, String tenantId);

    /** 상태를 바꾸기 전에 잡는다. 승인 요청과 화면 취소가 겹쳐도 하나씩 차례로 판정한다(기능명세서 부록 B.1). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.paymentId = :paymentId AND p.userId = :userId")
    Optional<Payment> findByPaymentIdAndUserIdForUpdate(String paymentId, String userId);

    /** mileage의 보류 대사용. 여러 지자체의 결제를 함께 묻는다(API-PAY-09). */
    List<Payment> findByPaymentIdIn(Collection<String> paymentIds);

    /**
     * 이 시각까지 유효했던 결제 대기. 모든 지자체에서 번갈아 고른다(D-PAY-13).
     *
     * @param excluded 이번 회차에 만료하지 못해 다시 고르지 않을 결제 번호
     */
    @NativeQuery("""
            SELECT p.*
            FROM payment p
            JOIN (SELECT payment_id,
                         row_number() OVER (PARTITION BY tenant_id ORDER BY expires_at, payment_id) AS turn
                  FROM payment
                  WHERE status = 'PENDING' AND expires_at <= :expiredBy AND payment_id <> ALL(:excluded)
                 ) due ON due.payment_id = p.payment_id
            ORDER BY due.turn, p.expires_at, p.payment_id
            LIMIT :limit
            """)
    List<Payment> findExpired(OffsetDateTime expiredBy, String[] excluded, int limit);

    /** 거래를 조회할 시각이 된 승인 중 결제와 거래 없음으로 끝낸 결제. 모든 지자체에서 번갈아 고른다(D-PAY-13). */
    @NativeQuery("""
            SELECT p.*
            FROM payment p
            JOIN (SELECT payment_id,
                         coalesce(next_check_at, late_check_at) AS due_at,
                         row_number() OVER (
                             PARTITION BY tenant_id ORDER BY coalesce(next_check_at, late_check_at), payment_id) AS turn
                  FROM payment
                  WHERE (status = 'APPROVING' AND next_check_at <= :now) OR late_check_at <= :now
                 ) due ON due.payment_id = p.payment_id
            ORDER BY due.turn, due.due_at, p.payment_id
            LIMIT :limit
            """)
    List<Payment> findDueChecks(OffsetDateTime now, int limit);
}
