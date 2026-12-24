package com.moduta.report.api.me;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.report.api.me.dto.MyReportDetailResponse;
import com.moduta.report.api.me.dto.MyReportSummaryResponse;
import com.moduta.report.api.me.dto.RegisterReportRequest;
import com.moduta.report.api.me.dto.RegisterReportResponse;
import com.moduta.report.api.me.mapper.MeReportApiMapper;
import com.moduta.report.application.report.GetMyReport;
import com.moduta.report.application.report.ListMyReports;
import com.moduta.report.application.report.RegisterReport;
import com.moduta.report.application.report.dto.ListMyReportsCommand;
import com.moduta.report.application.report.dto.MyReportDetailResult;
import com.moduta.report.application.report.dto.MyReportListResult;
import com.moduta.report.application.report.dto.RegisterReportResult;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportType;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API-RPT-01~03 시민 신고 등록 및 내 신고 내역·답변 조회 컨트롤러. */
@RestController
@RequestMapping("/me/report/reports")
@RequiredArgsConstructor
public class MeReportController {

    private final RegisterReport registerReport;
    private final ListMyReports listMyReports;
    private final GetMyReport getMyReport;
    private final MeReportApiMapper mapper;

    /** API-RPT-01 시민 신고 등록. */
    @PostMapping
    public ResponseEntity<ApiResponse<RegisterReportResponse>> registerReport(
            CurrentUser user, IdempotencyKey idempotencyKey, @Valid @RequestBody RegisterReportRequest request) {
        RegisterReportResult result = registerReport.execute(mapper.toCommand(request, user, idempotencyKey.value()));
        HttpStatus status = resolveRegisterStatus(result);
        return ResponseEntity.status(status).body(ApiResponse.of(mapper.toResponse(result)));
    }

    /** API-RPT-02 내 신고 목록. */
    @GetMapping
    public PageResponse<MyReportSummaryResponse> listMyReports(
            CurrentUser user,
            @RequestParam(required = false) @Nullable ReportStatus status,
            @RequestParam(required = false) @Nullable ReportType reportType,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Nullable Integer size) {
        MyReportListResult result = listMyReports.execute(ListMyReportsCommand.builder()
                .reporterId(user.userId())
                .status(status)
                .reportType(reportType)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(mapper.toSummaryResponses(result.getItems()), result.getNextCursor(), result.getSize());
    }

    /** API-RPT-03 내 신고 상세. */
    @GetMapping("/{reportId}")
    public ApiResponse<MyReportDetailResponse> getMyReport(CurrentUser user, @PathVariable String reportId) {
        MyReportDetailResult result = getMyReport.execute(user.userId(), reportId);
        return ApiResponse.of(mapper.toDetailResponse(result));
    }

    private static HttpStatus resolveRegisterStatus(RegisterReportResult result) {
        if (result.getIntakeStatus() == IntakeStatus.PENDING) {
            return HttpStatus.ACCEPTED;
        }
        return result.isNewlyConfirmed() ? HttpStatus.CREATED : HttpStatus.OK;
    }
}
