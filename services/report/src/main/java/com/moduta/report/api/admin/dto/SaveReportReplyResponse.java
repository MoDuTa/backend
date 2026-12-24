package com.moduta.report.api.admin.dto;

import com.moduta.report.domain.report.ReplyChangeKind;
import com.moduta.report.domain.report.ReportStatus;
import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RPT-07·11 공개 답변 저장 응답. */
@Getter
@Builder
public class SaveReportReplyResponse {

    private final String reportId;
    private final ReportStatus status;
    private final long version;
    private final String publicReply;
    private final OffsetDateTime repliedAt;
    private final int replySeq;
    private final @Nullable ReplyChangeKind changeKind;
}
