package com.moduta.payment.api.me.mapper;

import com.moduta.payment.api.me.dto.CancelPaymentResponse;
import com.moduta.payment.api.me.dto.GetMyPaymentResponse;
import com.moduta.payment.api.me.dto.ListMyPaymentsResponse;
import com.moduta.payment.api.me.dto.RequestPaymentApprovalRequest;
import com.moduta.payment.api.me.dto.RequestPaymentApprovalResponse;
import com.moduta.payment.application.payment.dto.ListedPaymentResult;
import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.payment.dto.RequestPaymentApprovalCommand;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-PAY-01·02·03·06의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MePaymentApiMapper {

    RequestPaymentApprovalCommand toCommand(String paymentId, String userId, RequestPaymentApprovalRequest request);

    RequestPaymentApprovalResponse toApprovalResponse(MyPaymentResult result);

    CancelPaymentResponse toCancelResponse(MyPaymentResult result);

    GetMyPaymentResponse toGetResponse(MyPaymentResult result);

    ListMyPaymentsResponse toListResponse(ListedPaymentResult result);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
