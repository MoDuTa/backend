package com.moduta.billing.api.me.mapper;

import com.moduta.billing.api.me.dto.GetPaymentResultResponse;
import com.moduta.billing.application.payment.dto.PaymentResult;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-BIL-10의 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MePaymentResultApiMapper {

    GetPaymentResultResponse toResponse(PaymentResult result);
}
