package com.moduta.simulator.api.ops.mapper;

import com.moduta.simulator.api.ops.dto.GetMockTransactionsResponse;
import com.moduta.simulator.application.pg.dto.GetMockTransactionsResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-SIM-10의 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface OpsMockTransactionApiMapper {

    GetMockTransactionsResponse toResponse(GetMockTransactionsResult result);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
