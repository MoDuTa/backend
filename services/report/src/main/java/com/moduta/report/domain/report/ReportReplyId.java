package com.moduta.report.domain.report;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;

/** report_reply 복합 기본키(report_id, reply_seq). */
@Embeddable
public record ReportReplyId(
        @Column(name = "report_id", length = 40, nullable = false)
        String reportId,

        @Column(name = "reply_seq", nullable = false) int replySeq)
        implements Serializable {}
