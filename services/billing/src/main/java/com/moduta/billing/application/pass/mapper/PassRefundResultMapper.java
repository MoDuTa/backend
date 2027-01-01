package com.moduta.billing.application.pass.mapper;

import com.moduta.billing.application.pass.dto.RefundPassResult;
import com.moduta.billing.domain.pass.PassRefund;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** F-BIL-04의 결과. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface PassRefundResultMapper {

    /**
     * 환불 시도의 지금 상태로 만든다.
     *
     * @param isCreated 이번 요청으로 환불을 접수했는지
     */
    RefundPassResult toResult(PassRefund refund, boolean isCreated);
}
