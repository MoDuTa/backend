package com.moduta.billing.application.arrears.mapper;

import com.moduta.billing.application.arrears.dto.ArrearsPaymentResult;
import com.moduta.billing.application.arrears.dto.ArrearsResult;
import com.moduta.billing.application.arrears.dto.ArrearsUserResult;
import com.moduta.billing.domain.arrears.Arrears;
import com.moduta.billing.domain.arrears.ArrearsPayment;
import com.moduta.billing.domain.arrears.ArrearsPaymentItem;
import com.moduta.billing.domain.arrears.UserUnpaidTotal;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** F-BIL-05·06·09의 결과. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface ArrearsResultMapper {

    @Mapping(target = "activeArrearsPaymentId", source = "activeRequestId")
    ArrearsResult toResult(Arrears arrears);

    @Mapping(target = "arrearsPaymentId", source = "payment.requestId")
    @Mapping(target = "isDelayGuided", source = "payment.awaitingPaymentId")
    ArrearsPaymentResult toPaymentResult(ArrearsPayment payment, List<ArrearsPaymentItem> items, boolean isCreated);

    @Mapping(target = "unpaidAmount", source = "amount")
    @Mapping(target = "unpaidCount", source = "count")
    ArrearsUserResult toUserResult(UserUnpaidTotal total);
}
