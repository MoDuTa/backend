package com.moduta.payment.application.refund.mapper;

import com.moduta.payment.application.refund.dto.TenantRefundResult;
import com.moduta.payment.domain.refund.RefundReadRepository.TenantRefund;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** 지자체 환불 목록의 한 줄을 기능의 결과로 바꾼다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface TenantRefundResultMapper {

    @Mapping(target = "isMock", expression = "java(refund.cardCancelAmount() > 0)")
    TenantRefundResult toResult(TenantRefund refund);
}
