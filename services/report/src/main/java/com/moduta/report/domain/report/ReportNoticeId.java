package com.moduta.report.domain.report;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import java.io.Serializable;

/** report_notice 복합 기본키(report_id, notice_type). */
@Embeddable
public record ReportNoticeId(
        @Column(name = "report_id", length = 40, nullable = false)
        String reportId,

        @Enumerated(EnumType.STRING) @Column(name = "notice_type", length = 20, nullable = false)
        NoticeType noticeType)
        implements Serializable {}
