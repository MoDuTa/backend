package com.moduta.payment.application.payment.mapper;

import com.moduta.payment.application.payment.dto.TenantPaymentResult;
import com.moduta.payment.domain.payment.PaymentReadRepository.TenantPayment;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** 지자체 결제 목록의 한 줄을 기능의 결과로 바꾼다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface TenantPaymentResultMapper {

    @Mapping(target = "isMock", expression = "java(payment.cardAmount() > 0)")
    TenantPaymentResult toResult(TenantPayment payment);
}
