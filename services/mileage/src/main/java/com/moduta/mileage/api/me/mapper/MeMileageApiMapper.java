package com.moduta.mileage.api.me.mapper;

import com.moduta.mileage.api.me.dto.MyMileageResponse;
import com.moduta.mileage.api.me.dto.RentalEarnsResponse;
import com.moduta.mileage.application.query.GetMyMileage;
import com.moduta.mileage.application.query.GetRentalEarns;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** API-MIL-06·08 시민 마일리지 조회 API 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface MeMileageApiMapper {

    ZoneOffset KST = ZoneOffset.ofHours(9);

    MyMileageResponse toMyMileageResponse(GetMyMileage.Result result);

    RentalEarnsResponse toRentalEarnsResponse(GetRentalEarns.Result result);

    default OffsetDateTime toKst(Instant instant) {
        return instant.atOffset(KST);
    }

    default String toDecimal(long value) {
        return Long.toString(value);
    }
}
