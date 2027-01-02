package com.moduta.payment.application.payment.mapper;

import com.moduta.payment.application.payment.dto.ListedPaymentResult;
import com.moduta.payment.domain.migration.MigratedPayment;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentItem;
import com.moduta.payment.domain.refund.Refund;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** 모두타 결제와 기존 서비스 결제를 내 결제 내역의 같은 모양으로 바꾼다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface ListedPaymentResultMapper {

    @Mapping(target = "isMock", expression = "java(payment.getCardAmount() > 0)")
    @Mapping(target = "productName", ignore = true)
    @Mapping(target = "legacyMethod", ignore = true)
    @Mapping(target = "methodType", ignore = true)
    @Mapping(target = "closedAtPrecision", ignore = true)
    ListedPaymentResult toResult(
            Payment payment, OffsetDateTime createdAt, List<PaymentItem> items, List<Refund> refunds);

    @Mapping(target = "isMock", expression = "java(refund.getCardCancelAmount() > 0)")
    @Mapping(target = "completedAtPrecision", ignore = true)
    ListedPaymentResult.Refund toRefund(Refund refund);

    /** 카드와 마일리지로 얼마씩 냈는지 알 수 없어 비운다. 생성 시각은 결제 시각과 같은 값이다. */
    @Mapping(target = "sourceType", constant = "MIGRATED")
    @Mapping(target = "sourceId", ignore = true)
    @Mapping(target = "cardAmount", ignore = true)
    @Mapping(target = "mileageAmount", ignore = true)
    @Mapping(target = "isMock", constant = "false")
    @Mapping(target = "createdAt", source = "closedAt")
    @Mapping(target = "items", expression = "java(java.util.List.of())")
    @Mapping(target = "refunds", source = "payment")
    ListedPaymentResult toResult(MigratedPayment payment);

    /** 환불한 결제면 완료된 환불 한 건이다. 접수 시각은 완료 시각과 같은 값이다. */
    default List<ListedPaymentResult.Refund> toRefunds(MigratedPayment payment) {
        @Nullable Integer amount = payment.getRefundAmount();
        return amount == null ? List.of() : List.of(toRefund(payment, amount));
    }

    @Mapping(target = "refundId", ignore = true)
    @Mapping(target = "paymentItemId", ignore = true)
    @Mapping(target = "amount", source = "refundAmount")
    @Mapping(target = "cardCancelAmount", ignore = true)
    @Mapping(target = "mileageRestoreAmount", ignore = true)
    @Mapping(target = "status", constant = "COMPLETED")
    @Mapping(target = "isMock", constant = "false")
    @Mapping(target = "acceptedAt", source = "payment.refundCompletedAt")
    @Mapping(target = "completedAt", source = "payment.refundCompletedAt")
    @Mapping(target = "completedAtPrecision", source = "payment.refundCompletedAtPrecision")
    ListedPaymentResult.Refund toRefund(MigratedPayment payment, int refundAmount);
}
