package com.moduta.report.api.central.mapper;

import com.moduta.report.api.central.dto.UnprocessedSummaryResponse;
import com.moduta.report.application.summary.dto.UnprocessedSummaryResult;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** API-RPT-12 미처리·장기 미처리 신고 집계 API 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface CentralReportApiMapper {

    ZoneOffset KST = ZoneOffset.ofHours(9);

    UnprocessedSummaryResponse toSummaryResponse(UnprocessedSummaryResult result);

    default OffsetDateTime toKst(Instant instant) {
        return instant.atOffset(KST);
    }
}
