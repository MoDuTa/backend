package com.moduta.billing.application.pass.mapper;

import com.moduta.billing.application.pass.dto.PassUsageResult;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassUsage;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** F-BIL-11 사용 기록과 이용권을 결과로 바꾼다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface PassUsageResultMapper {

    @Mapping(target = "status", source = "usage.status")
    @Mapping(target = "passId", source = "usage.passId")
    PassUsageResult toResult(PassUsage usage, Pass pass);
}
