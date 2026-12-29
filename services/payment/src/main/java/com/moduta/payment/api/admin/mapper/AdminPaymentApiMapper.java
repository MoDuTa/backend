package com.moduta.payment.api.admin.mapper;

import com.moduta.payment.api.admin.dto.TenantPaymentResponse;
import com.moduta.payment.api.admin.dto.TenantRefundResponse;
import com.moduta.payment.application.payment.dto.TenantPaymentResult;
import com.moduta.payment.application.refund.dto.TenantRefundResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-PAY-04·05의 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface AdminPaymentApiMapper {

    TenantPaymentResponse toResponse(TenantPaymentResult result);

    TenantRefundResponse toResponse(TenantRefundResult result);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
