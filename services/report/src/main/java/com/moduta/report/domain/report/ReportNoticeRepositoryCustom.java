package com.moduta.report.domain.report;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** F-RPT-07·09 신고별 알림 요청 중복 방지 INSERT 확장. */
public interface ReportNoticeRepositoryCustom {

    int insertIfAbsent(
            String reportId,
            NoticeType noticeType,
            Instant requestedAt,
            UUID eventId,
            @Nullable RealertScope realertScope,
            @Nullable CloseReason closeReason,
            @Nullable NoticeChannel channel);
}
