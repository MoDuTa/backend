package com.moduta.payment.domain.payment;

import java.util.List;
import java.util.Optional;
import org.springframework.data.repository.Repository;

/** 결제 항목. 번호를 직접 정하는 엔티티라 {@code save}는 열지 않는다. */
public interface PaymentItemRepository extends Repository<PaymentItem, String>, PaymentItemRepositoryCustom {

    /** 저장한 순서대로 */
    List<PaymentItem> findByPaymentIdAndTenantIdOrderByItemSeq(String paymentId, String tenantId);

    Optional<PaymentItem> findByPaymentItemIdAndPaymentIdAndTenantId(
            String paymentItemId, String paymentId, String tenantId);
}
