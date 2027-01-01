package com.moduta.billing.application.payment.mapper;

import com.moduta.billing.application.payment.dto.PaymentApplyStatus;
import com.moduta.billing.application.payment.dto.PaymentResult;
import com.moduta.billing.domain.arrears.ArrearsPayment;
import com.moduta.billing.domain.arrears.ArrearsPaymentStatus;
import com.moduta.billing.domain.pass.PurchaseOrder;
import com.moduta.billing.domain.pass.PurchaseOrderStatus;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** F-BIL-08의 결과. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface PaymentResultMapper {

    @Mapping(target = "sourceType", constant = PaymentResult.PASS_PURCHASE)
    @Mapping(target = "sourceId", source = "order.orderId")
    @Mapping(target = "applyStatus", source = "order.status")
    @Mapping(target = "paidArrearsCount", ignore = true)
    PaymentResult toOrderResult(PurchaseOrder order, Issuance issuance);

    @Mapping(target = "sourceType", constant = PaymentResult.ARREARS_PAYMENT)
    @Mapping(target = "sourceId", source = "payment.requestId")
    @Mapping(target = "applyStatus", source = "payment.status")
    @Mapping(target = "productName", ignore = true)
    @Mapping(target = "passId", ignore = true)
    PaymentResult toArrearsResult(ArrearsPayment payment, int paidArrearsCount, boolean isRentalRestricted);

    default PaymentApplyStatus toApplyStatus(PurchaseOrderStatus status) {
        return switch (status) {
            case PENDING -> PaymentApplyStatus.CHECKING;
            case COMPLETED -> PaymentApplyStatus.APPLIED;
            case CANCELED -> PaymentApplyStatus.ENDED;
        };
    }

    default PaymentApplyStatus toApplyStatus(ArrearsPaymentStatus status) {
        return switch (status) {
            case CHECKING -> PaymentApplyStatus.CHECKING;
            case APPLIED -> PaymentApplyStatus.APPLIED;
            case ENDED -> PaymentApplyStatus.ENDED;
        };
    }

    /**
     * 주문과 함께 답할 값.
     *
     * @param passId 이 주문으로 발급한 이용권. 발급 전이거나 취소됐으면 null
     */
    record Issuance(@Nullable String passId, boolean isRentalRestricted) {}
}
