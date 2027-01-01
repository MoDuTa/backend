package com.moduta.notification.api.me.notice.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-05 공지 게시·열람·삭제 */
public final class NoticeResponse {
    private NoticeResponse() {}

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Summary {
        private final String noticeId;
        private final String noticeType;
        private final String title;
        private final @Nullable String tenantId;

        @JsonInclude(JsonInclude.Include.NON_NULL)
        private final @Nullable List<String> tenantIds;

        private final OffsetDateTime postedAt;
        private final @Nullable OffsetDateTime effectiveAt;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Detail {
        private final String noticeId;
        private final String noticeType;
        private final String title;
        private final @Nullable String tenantId;

        @JsonInclude(JsonInclude.Include.NON_NULL)
        private final @Nullable List<String> tenantIds;

        private final OffsetDateTime postedAt;
        private final @Nullable OffsetDateTime effectiveAt;
        private final String body;
        private final @Nullable String documentRef;
        private final @Nullable String versionId;
    }
}
