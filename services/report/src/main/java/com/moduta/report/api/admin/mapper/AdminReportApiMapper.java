package com.moduta.report.api.admin.mapper;

import com.moduta.common.web.user.CurrentUser;
import com.moduta.report.api.admin.dto.AdminClosureResponse;
import com.moduta.report.api.admin.dto.AdminDecisionResponse;
import com.moduta.report.api.admin.dto.AdminReportDetailResponse;
import com.moduta.report.api.admin.dto.AdminReportSummaryResponse;
import com.moduta.report.api.admin.dto.DecideReportRequest;
import com.moduta.report.api.admin.dto.DecideReportResponse;
import com.moduta.report.api.admin.dto.SaveReportReplyRequest;
import com.moduta.report.api.admin.dto.SaveReportReplyResponse;
import com.moduta.report.application.decision.dto.DecideReportCommand;
import com.moduta.report.application.decision.dto.DecideReportResult;
import com.moduta.report.application.reply.dto.SaveReportReplyCommand;
import com.moduta.report.application.reply.dto.SaveReportReplyResult;
import com.moduta.report.application.report.AdminAccessScope;
import com.moduta.report.application.report.dto.AdminClosureResult;
import com.moduta.report.application.report.dto.AdminDecisionResult;
import com.moduta.report.application.report.dto.AdminReportDetailResult;
import com.moduta.report.application.report.dto.AdminReportSummaryResult;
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
import tools.jackson.databind.json.JsonMapper;

/** API-RPT-04~11 관리자·중앙 MASTER 신고 API 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface AdminReportApiMapper {

    ZoneOffset KST = ZoneOffset.ofHours(9);
    JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    AdminReportSummaryResponse toSummaryResponse(AdminReportSummaryResult result);

    List<AdminReportSummaryResponse> toSummaryResponses(List<AdminReportSummaryResult> results);

    @Mapping(target = "holdReleasedAt", source = "holdReleasedAt", qualifiedByName = "toNullableKst")
    @Mapping(target = "repliedAt", source = "repliedAt", qualifiedByName = "toNullableKst")
    @Mapping(target = "closure", source = "closure", qualifiedByName = "toNullableClosure")
    AdminReportDetailResponse toDetailResponse(AdminReportDetailResult result);

    @Mapping(target = "siteCheckedAt", source = "siteCheckedAt", qualifiedByName = "toNullableKst")
    @Mapping(target = "resultDetail", source = "resultDetail", qualifiedByName = "toJsonNode")
    AdminDecisionResponse toDecisionResponse(AdminDecisionResult result);

    List<AdminDecisionResponse> toDecisionResponses(List<AdminDecisionResult> results);

    @Mapping(target = "scope", source = "scope")
    @Mapping(target = "actorId", source = "user.userId")
    @Mapping(target = "actorRole", source = "user.role")
    @Mapping(target = "actorTenantId", source = "user.tenantId")
    @Mapping(target = "requestId", source = "requestId")
    @Mapping(target = "reportId", source = "reportId")
    @Mapping(target = "version", source = "request.version")
    @Mapping(target = "decision", source = "request.decision")
    @Mapping(target = "handlingMethod", source = "request.handlingMethod")
    @Mapping(target = "returnStationId", source = "request.returnStationId")
    @Mapping(target = "siteResult", source = "request.siteResult")
    @Mapping(target = "siteCheckedAt", source = "request.siteCheckedAt", qualifiedByName = "toNullableInstant")
    @Mapping(target = "siteStationId", source = "request.siteStationId")
    @Mapping(target = "memo", source = "request.memo")
    @Mapping(target = "publicReply", source = "request.publicReply")
    DecideReportCommand toDecideCommand(
            DecideReportRequest request, AdminAccessScope scope, CurrentUser user, String requestId, String reportId);

    @Mapping(target = "resultDetail", source = "resultDetail", qualifiedByName = "toJsonNode")
    @Mapping(target = "repliedAt", source = "repliedAt", qualifiedByName = "toNullableKst")
    DecideReportResponse toDecideResponse(DecideReportResult result);

    @Mapping(target = "scope", source = "scope")
    @Mapping(target = "actorId", source = "user.userId")
    @Mapping(target = "actorRole", source = "user.role")
    @Mapping(target = "actorTenantId", source = "user.tenantId")
    @Mapping(target = "requestId", source = "requestId")
    @Mapping(target = "reportId", source = "reportId")
    @Mapping(target = "version", source = "request.version")
    @Mapping(target = "publicReply", source = "request.publicReply")
    SaveReportReplyCommand toReplyCommand(
            SaveReportReplyRequest request,
            AdminAccessScope scope,
            CurrentUser user,
            String requestId,
            String reportId);

    SaveReportReplyResponse toReplyResponse(SaveReportReplyResult result);

    default OffsetDateTime toKst(Instant instant) {
        return instant.atOffset(KST);
    }

    @Named("toNullableKst")
    default @Nullable OffsetDateTime toNullableKst(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(KST);
    }

    @Named("toNullableInstant")
    default @Nullable Instant toNullableInstant(@Nullable OffsetDateTime dateTime) {
        return dateTime == null ? null : dateTime.toInstant();
    }

    @Named("toNullableClosure")
    default @Nullable AdminClosureResponse toNullableClosure(@Nullable AdminClosureResult closure) {
        if (closure == null) {
            return null;
        }
        return AdminClosureResponse.builder()
                .closeReason(closure.getCloseReason())
                .closedAt(toKst(closure.getClosedAt()))
                .centerId(closure.getCenterId())
                .build();
    }

    @Named("toJsonNode")
    default @Nullable JsonNode toJsonNode(@Nullable String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return null;
        }
        return JSON_MAPPER.readTree(rawJson);
    }
}
