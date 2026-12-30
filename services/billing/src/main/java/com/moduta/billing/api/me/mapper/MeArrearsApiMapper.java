package com.moduta.billing.api.me.mapper;

import com.moduta.billing.api.me.dto.MyArrearsResponse;
import com.moduta.billing.api.me.dto.MyRentalChargeResponse;
import com.moduta.billing.api.me.dto.PayArrearsRequest;
import com.moduta.billing.api.me.dto.PayArrearsResponse;
import com.moduta.billing.application.arrears.dto.ArrearsPaymentResult;
import com.moduta.billing.application.arrears.dto.ArrearsResult;
import com.moduta.billing.application.arrears.dto.MyArrearsResult;
import com.moduta.billing.application.arrears.dto.PayArrearsCommand;
import com.moduta.billing.application.charge.dto.RentalChargeResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-BIL-06~08의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MeArrearsApiMapper {

    default MyArrearsResponse toResponse(MyArrearsResult result) {
        return MyArrearsResponse.builder()
                .summary(toSummary(result.getSummary()))
                .items(result.getPage().items().stream().map(this::toItem).toList())
                .build();
    }

    MyArrearsResponse.Summary toSummary(MyArrearsResult.Summary summary);

    MyArrearsResponse.Item toItem(ArrearsResult result);

    /** 미납을 고르지 않은 요청은 null 그대로 넘긴다. 빈 목록은 요청 검증이 막는다. */
    default PayArrearsCommand toCommand(String userId, String requestKey, PayArrearsRequest request) {
        return PayArrearsCommand.builder()
                .userId(userId)
                .requestKey(requestKey)
                .tenantId(Objects.requireNonNull(request.getTenantId()))
                .arrearsIds(request.getArrearsIds())
                .build();
    }

    PayArrearsResponse toResponse(ArrearsPaymentResult result);

    MyRentalChargeResponse toResponse(RentalChargeResult result);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
