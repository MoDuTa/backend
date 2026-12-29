package com.moduta.payment.application.refund.mapper;

import com.moduta.payment.application.refund.dto.RefundResult;
import com.moduta.payment.domain.refund.Refund;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** 환불을 기능의 결과로 바꾼다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface RefundResultMapper {

    RefundResult toResult(Refund refund);
}
