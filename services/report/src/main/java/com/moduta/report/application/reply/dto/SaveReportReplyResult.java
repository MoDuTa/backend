package com.moduta.report.application.reply.dto;

import com.moduta.report.domain.report.ReplyChangeKind;
import com.moduta.report.domain.report.ReportStatus;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-03 공개 답변 단독 저장 결과. */
@Getter
@Builder
public class SaveReportReplyResult {

    private final String reportId;
    private final ReportStatus status;
    private final long version;
    private final String publicReply;
    private final Instant repliedAt;
    private final int replySeq;
    private final @Nullable ReplyChangeKind changeKind;
}
