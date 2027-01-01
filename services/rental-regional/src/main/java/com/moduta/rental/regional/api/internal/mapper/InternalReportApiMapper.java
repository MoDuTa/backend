package com.moduta.rental.regional.api.internal.mapper;

import com.moduta.rental.regional.api.internal.dto.ApplyBreakdownReportRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyBreakdownReportResponse;
import com.moduta.rental.regional.api.internal.dto.ApplySiteCheckRequest;
import com.moduta.rental.regional.api.internal.dto.ApplySiteCheckResponse;
import com.moduta.rental.regional.application.report.dto.ApplyBreakdownReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyBreakdownReportResult;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-32·33의 요청과 응답. 거절 사유가 없으면 반영한 것이다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalReportApiMapper {

    ApplyBreakdownReportCommand toCommand(String bikeNo, ApplyBreakdownReportRequest request);

    ApplySiteCheckCommand toCommand(String bikeNo, ApplySiteCheckRequest request);

    @Mapping(
            target = "result",
            expression = "java(result.rejectCode() == null ? \"INSPECTION_REQUESTED\" : \"REJECTED\")")
    @Mapping(target = "finalResult", constant = "true")
    // 빌더의 setSeq를 MapStruct가 seq의 setter로 읽는다
    @Mapping(target = "seq", source = "setSeq")
    ApplyBreakdownReportResponse toResponse(ApplyBreakdownReportResult result);

    @Mapping(target = "result", expression = "java(toResultCode(result))")
    @Mapping(target = "finalResult", constant = "true")
    ApplySiteCheckResponse toResponse(ApplySiteCheckResult result);

    ApplySiteCheckResponse.BikeStateResponse toResponse(ApplySiteCheckResult.BikeState bike);

    default String toResultCode(ApplySiteCheckResult result) {
        if (result.rejectCode() != null) {
            return "REJECTED";
        }
        return switch (result.siteResult()) {
            case NOT_FOUND -> "LOST_SET";
            case RELOCATED -> "RELOCATED";
        };
    }

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
