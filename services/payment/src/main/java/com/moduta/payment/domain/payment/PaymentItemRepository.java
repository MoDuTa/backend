package com.moduta.payment.domain.payment;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.repository.Repository;

/** 결제 항목. 번호를 직접 정하는 엔티티라 {@code save}는 열지 않는다. */
public interface PaymentItemRepository extends Repository<PaymentItem, String>, PaymentItemRepositoryCustom {

    /** 저장한 순서대로 */
    List<PaymentItem> findByPaymentIdAndTenantIdOrderByItemSeq(String paymentId, String tenantId);

    /** 여러 결제의 항목을 결제마다 저장한 순서대로. 항목에는 회원 번호가 없어 본인 것으로 확인한 결제 번호만 넘긴다. */
    List<PaymentItem> findByPaymentIdInOrderByItemSeq(Collection<String> paymentIds);

    Optional<PaymentItem> findByPaymentItemIdAndPaymentIdAndTenantId(
            String paymentItemId, String paymentId, String tenantId);
}
