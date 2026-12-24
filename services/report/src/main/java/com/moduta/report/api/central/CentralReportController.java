package com.moduta.report.api.central;

import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.report.api.admin.dto.AdminReportDetailResponse;
import com.moduta.report.api.admin.dto.AdminReportSummaryResponse;
import com.moduta.report.api.admin.dto.DecideReportRequest;
import com.moduta.report.api.admin.dto.DecideReportResponse;
import com.moduta.report.api.admin.dto.SaveReportReplyRequest;
import com.moduta.report.api.admin.dto.SaveReportReplyResponse;
import com.moduta.report.api.admin.mapper.AdminReportApiMapper;
import com.moduta.report.api.central.dto.UnprocessedSummaryResponse;
import com.moduta.report.api.central.mapper.CentralReportApiMapper;
import com.moduta.report.application.decision.DecideReport;
import com.moduta.report.application.decision.dto.DecideReportResult;
import com.moduta.report.application.reply.SaveReportReply;
import com.moduta.report.application.reply.dto.SaveReportReplyResult;
import com.moduta.report.application.report.AdminAccessScope;
import com.moduta.report.application.report.GetAdminReport;
import com.moduta.report.application.report.ListAdminReports;
import com.moduta.report.application.report.dto.AdminReportDetailResult;
import com.moduta.report.application.report.dto.AdminReportListResult;
import com.moduta.report.application.report.dto.ListAdminReportsCommand;
import com.moduta.report.application.summary.GetUnprocessedSummary;
import com.moduta.report.application.summary.dto.UnprocessedSummaryResult;
import com.moduta.report.domain.report.DecisionStatus;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportType;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API-RPT-08~12 중앙 관리자 종료 지자체 신고 처리 및 미처리 집계 컨트롤러. */
@RestController
@RequestMapping("/central/report")
@RequiredArgsConstructor
public class CentralReportController {

    private final ListAdminReports listAdminReports;
    private final GetAdminReport getAdminReport;
    private final DecideReport decideReport;
    private final SaveReportReply saveReportReply;
    private final GetUnprocessedSummary getUnprocessedSummary;
    private final AdminReportApiMapper adminMapper;
    private final CentralReportApiMapper centralMapper;

    /** API-RPT-08 종료 지자체 신고 목록. */
    @GetMapping("/reports")
    public PageResponse<AdminReportSummaryResponse> listReports(
            CurrentUser user,
            @RequestParam(required = false) @Nullable ReportStatus status,
            @RequestParam(required = false) @Nullable ReportType reportType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable
                    LocalDate receivedFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable
                    LocalDate receivedTo,
            @RequestParam(required = false) @Nullable String bikeNo,
            @RequestParam(name = "isLongPending", required = false) @Nullable Boolean isLongPending,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Nullable Integer size) {
        AdminReportListResult result = listAdminReports.execute(ListAdminReportsCommand.builder()
                .scope(AdminAccessScope.CENTRAL_MASTER)
                .actorRole(user.role())
                .actorTenantId(user.tenantId())
                .status(status)
                .reportType(reportType)
                .receivedFrom(receivedFrom)
                .receivedTo(receivedTo)
                .bikeNo(bikeNo)
                .longPendingOnly(isLongPending)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(
                adminMapper.toSummaryResponses(result.getItems()), result.getNextCursor(), result.getSize());
    }

    /** API-RPT-09 종료 지자체 신고 상세. */
    @GetMapping("/reports/{reportId}")
    public ApiResponse<AdminReportDetailResponse> getReport(CurrentUser user, @PathVariable String reportId) {
        AdminReportDetailResult result =
                getAdminReport.execute(AdminAccessScope.CENTRAL_MASTER, user.role(), user.tenantId(), reportId);
        return ApiResponse.of(adminMapper.toDetailResponse(result));
    }

    /** API-RPT-10 종료 지자체 처리 결정. */
    @PostMapping("/reports/{reportId}/decisions")
    public ResponseEntity<ApiResponse<DecideReportResponse>> decideReport(
            CurrentUser user,
            @RequestHeader(value = ModutaHeaders.REQUEST_ID, required = false) @Nullable String requestId,
            @PathVariable String reportId,
            @Valid @RequestBody DecideReportRequest request) {
        DecideReportResult result = decideReport.execute(adminMapper.toDecideCommand(
                request, AdminAccessScope.CENTRAL_MASTER, user, resolveRequestId(requestId), reportId));
        HttpStatus status = result.getDecisionStatus() == DecisionStatus.PENDING ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.of(adminMapper.toDecideResponse(result)));
    }

    /** API-RPT-11 종료 지자체 공개 답변 저장. */
    @PutMapping("/reports/{reportId}/reply")
    public ApiResponse<SaveReportReplyResponse> saveReply(
            CurrentUser user,
            @RequestHeader(value = ModutaHeaders.REQUEST_ID, required = false) @Nullable String requestId,
            @PathVariable String reportId,
            @Valid @RequestBody SaveReportReplyRequest request) {
        SaveReportReplyResult result = saveReportReply.execute(adminMapper.toReplyCommand(
                request, AdminAccessScope.CENTRAL_MASTER, user, resolveRequestId(requestId), reportId));
        return ApiResponse.of(adminMapper.toReplyResponse(result));
    }

    /** API-RPT-12 미처리·장기 미처리 신고 집계. */
    @GetMapping("/unprocessed-summary")
    public ApiResponse<UnprocessedSummaryResponse> getUnprocessedSummary(CurrentUser user) {
        UnprocessedSummaryResult result = getUnprocessedSummary.execute(user.role());
        return ApiResponse.of(centralMapper.toSummaryResponse(result));
    }

    private static String resolveRequestId(@Nullable String requestId) {
        if (requestId != null && !requestId.isBlank()) {
            return requestId.strip();
        }
        String mdcRequestId = LogContext.requestId();
        return (mdcRequestId != null && !mdcRequestId.isBlank())
                ? mdcRequestId
                : UUID.randomUUID().toString();
    }
}
