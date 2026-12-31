package com.moduta.settlement.api.central.mapper;

import com.moduta.settlement.api.central.dto.MonthlySettlementResponse;
import com.moduta.settlement.api.central.dto.MonthlySettlementSummaryResponse;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementResult;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementSummaryResult;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-SET-02·03의 응답 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface CentralSettlementApiMapper {

    MonthlySettlementResponse toResponse(MonthlySettlementResult result);

    MonthlySettlementSummaryResponse toResponse(MonthlySettlementSummaryResult result);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }

    default String toMonth(LocalDate month) {
        return YearMonth.from(month).toString();
    }
}
