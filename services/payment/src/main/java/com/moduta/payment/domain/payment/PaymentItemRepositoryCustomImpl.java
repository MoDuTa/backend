package com.moduta.payment.domain.payment;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class PaymentItemRepositoryCustomImpl implements PaymentItemRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public void insertAll(List<PaymentItem> items) {
        for (PaymentItem item : items) {
            jdbc.sql("""
                    INSERT INTO payment_item
                        (payment_item_id, payment_id, tenant_id, item_seq, item_type, source_item_id, amount)
                    VALUES (:paymentItemId, :paymentId, :tenantId, :itemSeq, :itemType, :sourceItemId, :amount)
                    """)
                    .param("paymentItemId", item.getPaymentItemId())
                    .param("paymentId", item.getPaymentId())
                    .param("tenantId", item.getTenantId())
                    .param("itemSeq", item.getItemSeq())
                    .param("itemType", item.getItemType().name())
                    .param("sourceItemId", item.getSourceItemId())
                    .param("amount", item.getAmount())
                    .update();
        }
    }
}
