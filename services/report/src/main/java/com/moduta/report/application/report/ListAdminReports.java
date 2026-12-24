package com.moduta.report.application.report;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_PERIOD;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.report.application.report.dto.AdminReportListResult;
import com.moduta.report.application.report.dto.AdminReportSummaryResult;
import com.moduta.report.application.report.dto.ListAdminReportsCommand;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.AdminReportSummaryRow;
import com.moduta.report.domain.report.ReportStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-RPT-02 관리자·중앙 MASTER 신고 목록 조회. */
@Component
@RequiredArgsConstructor
public class ListAdminReports {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 50;
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String BIKE_NO_PATTERN = "^[0-9]{3}-[0-9]{6}$";

    private final ReportAccessGuard accessGuard;
    private final ReportRepository reportRepository;
    private final CursorCodec cursorCodec;
    private final Clock clock;

    public record AdminReportCursor(Instant receivedAt, String reportId) {}

    @Transactional(readOnly = true)
    public AdminReportListResult execute(ListAdminReportsCommand command) {
        accessGuard.checkAdminAccess(command.getScope(), command.getActorRole(), command.getActorTenantId());

        if (command.getReceivedFrom() != null
                && command.getReceivedTo() != null
                && command.getReceivedFrom().isAfter(command.getReceivedTo())) {
            throw new BusinessException(RPT_INVALID_PERIOD);
        }
        String bikeNo = normalizeBikeNo(command.getBikeNo());
        int size = resolveSize(command.getSize());
        boolean longPendingOnly = Boolean.TRUE.equals(command.getLongPendingOnly());

        AdminReportCursor cursorKey = cursorCodec.decode(
                command.getCursor(),
                AdminReportCursor.class,
                command.getStatus(),
                command.getReportType(),
                command.getReceivedFrom(),
                command.getReceivedTo(),
                bikeNo,
                longPendingOnly);

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant receivedFromInclusive = command.getReceivedFrom() == null
                ? null
                : command.getReceivedFrom().atStartOfDay().toInstant(KST);
        Instant receivedToExclusive = command.getReceivedTo() == null
                ? null
                : command.getReceivedTo().plusDays(1).atStartOfDay().toInstant(KST);
        Instant longPendingCutoff = longPendingOnly ? now.minus(Report.LONG_UNPROCESSED_THRESHOLD) : null;

        List<AdminReportSummaryRow> rows = reportRepository.findAdminReports(
                command.getStatus(),
                command.getReportType(),
                receivedFromInclusive,
                receivedToExclusive,
                bikeNo,
                longPendingCutoff,
                cursorKey == null ? null : cursorKey.receivedAt(),
                cursorKey == null ? null : cursorKey.reportId(),
                size + 1);

        boolean hasNext = rows.size() > size;
        List<AdminReportSummaryRow> pageRows = hasNext ? rows.subList(0, size) : rows;

        List<AdminReportSummaryResult> items = pageRows.stream()
                .map(row -> AdminReportSummaryResult.builder()
                        .reportId(row.reportId())
                        .reportType(row.reportType())
                        .subType(row.subType())
                        .bikeNo(row.bikeNo())
                        .status(row.status())
                        .finalDecision(row.finalDecision())
                        .hasReply(row.hasReply())
                        .receivedAt(row.receivedAt())
                        .elapsedMinutes(computeElapsedMinutes(row.receivedAt(), row.status(), row.closedAt(), now))
                        .longPending(isLongPending(row.status(), row.receivedAt(), now))
                        .build())
                .toList();

        String nextCursor = null;
        if (hasNext && !pageRows.isEmpty()) {
            AdminReportSummaryRow last = pageRows.get(pageRows.size() - 1);
            nextCursor = cursorCodec.encode(
                    new AdminReportCursor(last.receivedAt(), last.reportId()),
                    command.getStatus(),
                    command.getReportType(),
                    command.getReceivedFrom(),
                    command.getReceivedTo(),
                    bikeNo,
                    longPendingOnly);
        }

        return AdminReportListResult.builder()
                .items(items)
                .nextCursor(nextCursor)
                .size(size)
                .build();
    }

    static long computeElapsedMinutes(
            Instant receivedAt, ReportStatus status, @Nullable Instant closedAt, Instant now) {
        Instant end = (status == ReportStatus.CLOSED && closedAt != null) ? closedAt : now;
        return Math.max(0L, Duration.between(receivedAt, end).toMinutes());
    }

    static boolean isLongPending(ReportStatus status, Instant receivedAt, Instant now) {
        return status.isOpen() && now.isAfter(receivedAt.plus(Report.LONG_UNPROCESSED_THRESHOLD));
    }

    private static @Nullable String normalizeBikeNo(@Nullable String bikeNo) {
        if (bikeNo == null) {
            return null;
        }
        String trimmed = bikeNo.strip();
        if (!trimmed.matches(BIKE_NO_PATTERN)) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return trimmed;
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
