package com.moduta.mileage.api.internal.mapper;

import com.moduta.mileage.api.internal.dto.ReservePaymentMileageResponse;
import com.moduta.mileage.application.payment.ReservePaymentMileage;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** API-MIL-11 내부 결제 마일리지 보류 API 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface InternalPaymentApiMapper {

    ZoneOffset KST = ZoneOffset.ofHours(9);

    ReservePaymentMileageResponse toResponse(ReservePaymentMileage.Result result);

    default OffsetDateTime toKst(Instant instant) {
        return instant.atOffset(KST);
    }
}
