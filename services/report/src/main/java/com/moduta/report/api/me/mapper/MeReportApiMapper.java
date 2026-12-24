package com.moduta.report.api.me.mapper;

import com.moduta.common.web.user.CurrentUser;
import com.moduta.report.api.me.dto.MyReportDetailResponse;
import com.moduta.report.api.me.dto.MyReportSummaryResponse;
import com.moduta.report.api.me.dto.RegisterReportRequest;
import com.moduta.report.api.me.dto.RegisterReportResponse;
import com.moduta.report.application.report.dto.MyReportDetailResult;
import com.moduta.report.application.report.dto.MyReportSummaryResult;
import com.moduta.report.application.report.dto.RegisterReportCommand;
import com.moduta.report.application.report.dto.RegisterReportResult;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.NullValueMappingStrategy;
import tools.jackson.databind.JsonNode;

/** API-RPT-01~03 시민 신고 API 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface MeReportApiMapper {

    ZoneOffset KST = ZoneOffset.ofHours(9);

    @Mapping(target = "reporterId", source = "user.userId")
    @Mapping(target = "sessionType", source = "user.sessionType")
    @Mapping(target = "requestKey", source = "requestKey")
    @Mapping(target = "reportType", source = "request.reportType")
    @Mapping(target = "subType", source = "request.subType")
    @Mapping(target = "unlockTarget", source = "request.unlockTarget")
    @Mapping(target = "rentRequestId", source = "request.rentRequestId")
    @Mapping(target = "rentalId", source = "request.rentalId")
    @Mapping(target = "bikeNo", source = "request.bikeNo")
    @Mapping(target = "content", source = "request.content")
    @Mapping(target = "locationLat", source = "request.locationLat")
    @Mapping(target = "locationLng", source = "request.locationLng")
    @Mapping(target = "lockedStationId", source = "request.lockedStationId")
    @Mapping(target = "sessionEndEvidence", expression = "java(toJsonString(request.getSessionEndEvidence()))")
    RegisterReportCommand toCommand(RegisterReportRequest request, CurrentUser user, String requestKey);

    RegisterReportResponse toResponse(RegisterReportResult result);

    MyReportSummaryResponse toSummaryResponse(MyReportSummaryResult result);

    List<MyReportSummaryResponse> toSummaryResponses(List<MyReportSummaryResult> results);

    @Mapping(target = "repliedAt", source = "repliedAt", qualifiedByName = "toNullableKst")
    MyReportDetailResponse toDetailResponse(MyReportDetailResult result);

    default OffsetDateTime toKst(Instant instant) {
        return instant.atOffset(KST);
    }

    @Named("toNullableKst")
    default @Nullable OffsetDateTime toNullableKst(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(KST);
    }

    default @Nullable String toJsonString(@Nullable JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw new com.moduta.common.core.error.BusinessException(
                    com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT);
        }
        return node.toString();
    }
}
