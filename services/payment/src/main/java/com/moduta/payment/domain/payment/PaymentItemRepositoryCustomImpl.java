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

    @Override
    public int reserveRefund(PaymentItem item, int cardCancelAmount, int mileageRestoreAmount) {
        return jdbc.sql("""
                UPDATE payment_item
                SET refunded_card_amount = refunded_card_amount + :card,
                    refunded_mileage_amount = refunded_mileage_amount + :mileage
                WHERE payment_item_id = :paymentItemId AND tenant_id = :tenantId
                  AND refunded_card_amount = :readCard AND refunded_mileage_amount = :readMileage
                """)
                .param("card", cardCancelAmount)
                .param("mileage", mileageRestoreAmount)
                .param("paymentItemId", item.getPaymentItemId())
                .param("tenantId", item.getTenantId())
                .param("readCard", item.getRefundedCardAmount())
                .param("readMileage", item.getRefundedMileageAmount())
                .update();
    }

    @Override
    public void releaseRefund(String paymentItemId, String tenantId, int cardCancelAmount, int mileageRestoreAmount) {
        jdbc.sql("""
                UPDATE payment_item
                SET refunded_card_amount = refunded_card_amount - :card,
                    refunded_mileage_amount = refunded_mileage_amount - :mileage
                WHERE payment_item_id = :paymentItemId AND tenant_id = :tenantId
                """)
                .param("card", cardCancelAmount)
                .param("mileage", mileageRestoreAmount)
                .param("paymentItemId", paymentItemId)
                .param("tenantId", tenantId)
                .update();
    }
}
