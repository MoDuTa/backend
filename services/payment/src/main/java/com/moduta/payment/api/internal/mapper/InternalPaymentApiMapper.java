package com.moduta.payment.api.internal.mapper;

import com.moduta.payment.api.internal.dto.CreatePaymentRequest;
import com.moduta.payment.api.internal.dto.CreatePaymentResponse;
import com.moduta.payment.api.internal.dto.PaymentStatusResponse;
import com.moduta.payment.application.payment.dto.CreatePaymentCommand;
import com.moduta.payment.application.payment.dto.PaymentResult;
import com.moduta.payment.application.payment.dto.PaymentStatusResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-PAY-07·09의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalPaymentApiMapper {

    CreatePaymentCommand toCommand(CreatePaymentRequest request);

    CreatePaymentResponse toResponse(PaymentResult result);

    List<PaymentStatusResponse> toStatusResponses(List<PaymentStatusResult> results);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
