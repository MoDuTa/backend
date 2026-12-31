package com.moduta.notification.application.notice.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-05 공지 게시·열람·삭제 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class NoticeResult {
    private final String noticeId;
    private final String noticeType;
    private final String title;
    private final @Nullable String tenantId;
    private final @Nullable List<String> tenantIds;
    private final OffsetDateTime postedAt;
    private final @Nullable OffsetDateTime effectiveAt;
    private final @Nullable String body;
    private final @Nullable String documentRef;
    private final @Nullable String versionId;
}
