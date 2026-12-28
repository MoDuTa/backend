package com.moduta.payment.application.payment.mapper;

import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.payment.dto.PaymentResult;
import com.moduta.payment.application.payment.dto.PaymentStatusResult;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentItem;
import com.moduta.payment.domain.payment.PendingReason;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** 결제를 기능의 결과로 바꾼다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface PaymentResultMapper {

    PaymentResult toResult(Payment payment, List<PaymentItem> items);

    @Mapping(target = "pendingReason", ignore = true)
    MyPaymentResult toMyResult(Payment payment);

    MyPaymentResult toMyResult(Payment payment, PendingReason pendingReason);

    @Mapping(target = "isFound", constant = "true")
    PaymentStatusResult toStatusResult(Payment payment);
}
