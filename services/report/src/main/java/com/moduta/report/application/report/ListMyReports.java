package com.moduta.report.application.report;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.report.application.report.dto.ListMyReportsCommand;
import com.moduta.report.application.report.dto.MyReportListResult;
import com.moduta.report.application.report.dto.MyReportSummaryResult;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.MyReportSummaryRow;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-RPT-04 내 신고 내역 · 답변 조회(목록). */
@Component
@RequiredArgsConstructor
public class ListMyReports {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 50;

    private final ReportRepository reportRepository;
    private final CursorCodec cursorCodec;
    private final DeploymentNames deploymentNames;

    public record MyReportCursor(Instant receivedAt, String reportId) {}

    @Transactional(readOnly = true)
    public MyReportListResult execute(ListMyReportsCommand command) {
        int size = resolveSize(command.getSize());
        MyReportCursor cursorKey = cursorCodec.decode(
                command.getCursor(), MyReportCursor.class, command.getStatus(), command.getReportType());

        List<MyReportSummaryRow> rows = reportRepository.findMyReports(
                command.getReporterId(),
                command.getStatus(),
                command.getReportType(),
                cursorKey == null ? null : cursorKey.receivedAt(),
                cursorKey == null ? null : cursorKey.reportId(),
                size + 1);

        boolean hasNext = rows.size() > size;
        List<MyReportSummaryRow> pageRows = hasNext ? rows.subList(0, size) : rows;
        String tenantId = deploymentNames.tenantId().orElseThrow().value();

        List<MyReportSummaryResult> items = pageRows.stream()
                .map(row -> MyReportSummaryResult.builder()
                        .reportId(row.reportId())
                        .tenantId(tenantId)
                        .reportType(row.reportType())
                        .subType(row.subType())
                        .bikeNo(row.bikeNo())
                        .status(row.status())
                        .intakeStatus(row.intakeStatus())
                        .correctionPending(row.correctionPending())
                        .closeReason(row.closeReason())
                        .hasReply(row.hasReply())
                        .receivedAt(row.receivedAt())
                        .build())
                .toList();

        String nextCursor = null;
        if (hasNext && !pageRows.isEmpty()) {
            MyReportSummaryRow last = pageRows.get(pageRows.size() - 1);
            nextCursor = cursorCodec.encode(
                    new MyReportCursor(last.receivedAt(), last.reportId()),
                    command.getStatus(),
                    command.getReportType());
        }

        return MyReportListResult.builder()
                .items(items)
                .nextCursor(nextCursor)
                .size(size)
                .build();
    }

    private static int resolveSize(@Nullable Integer size) {
        if (size == null) {
            return DEFAULT_SIZE;
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return size;
    }
}
