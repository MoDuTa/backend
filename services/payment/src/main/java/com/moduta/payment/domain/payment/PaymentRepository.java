package com.moduta.payment.domain.payment;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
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

    /** 상태를 바꾸기 전에 잡는다. 승인 요청과 화면 취소가 겹쳐도 하나씩 차례로 판정한다(기능명세서 부록 B.1). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.paymentId = :paymentId AND p.userId = :userId")
    Optional<Payment> findByPaymentIdAndUserIdForUpdate(String paymentId, String userId);

    /** mileage의 보류 대사용. 여러 지자체의 결제를 함께 묻는다(API-PAY-09). */
    List<Payment> findByPaymentIdIn(Collection<String> paymentIds);
}
