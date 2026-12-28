package com.moduta.report.application.recovery;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.report.application.recovery.dto.RecoveryTargetListResult;
import com.moduta.report.application.recovery.dto.RecoveryTargetResult;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.RecoveryTargetRow;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-RPT-06 회수 대상 신고 상태 조회(회수 필요 신고 목록). */
@Component
@RequiredArgsConstructor
public class ListRecoveryTargets {

    static final int CONTENT_SUMMARY_MAX_LENGTH = 100;
    private static final int DEFAULT_SIZE = 500;
    private static final int MAX_SIZE = 500;

    private final ReportRepository reportRepository;
    private final CursorCodec cursorCodec;

    public record RecoveryTargetCursor(String reportId) {}

    @Transactional(readOnly = true)
    public RecoveryTargetListResult execute(@Nullable String cursor, @Nullable Integer size) {
        int resolvedSize = resolveSize(size);
        RecoveryTargetCursor decoded = cursorCodec.decode(cursor, RecoveryTargetCursor.class);

        List<RecoveryTargetRow> rows =
                reportRepository.findRecoveryTargets(decoded == null ? null : decoded.reportId(), resolvedSize + 1);

        boolean hasNext = rows.size() > resolvedSize;
        List<RecoveryTargetRow> pageRows = hasNext ? rows.subList(0, resolvedSize) : rows;

        List<RecoveryTargetResult> items = pageRows.stream()
                .map(row -> RecoveryTargetResult.builder()
                        .reportId(row.reportId())
                        .bikeNo(row.bikeNo())
                        .reportType(row.reportType())
                        .subType(row.subType())
                        .contentSummary(summarizeContent(row.content()))
                        .receivedAt(row.receivedAt())
                        .build())
                .toList();

        String nextCursor = null;
        if (hasNext && !pageRows.isEmpty()) {
            RecoveryTargetRow last = pageRows.get(pageRows.size() - 1);
            nextCursor = cursorCodec.encode(new RecoveryTargetCursor(last.reportId()));
        }

        return RecoveryTargetListResult.builder()
                .items(items)
                .nextCursor(nextCursor)
                .size(resolvedSize)
                .build();
    }

    static String summarizeContent(@Nullable String content) {
        if (content == null) {
            return "";
        }
        if (content.codePointCount(0, content.length()) <= CONTENT_SUMMARY_MAX_LENGTH) {
            return content;
        }
        return content.substring(0, content.offsetByCodePoints(0, CONTENT_SUMMARY_MAX_LENGTH));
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
