package com.moduta.notification.api.central.notice.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.*;

/** F-NTF-05 공지 게시·열람·삭제 */
public final class NoticeWriteResponse {
    private NoticeWriteResponse() {}

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Posted {
        private final String noticeId;
        private final String noticeType;
        private final String status;
        private final OffsetDateTime postedAt;

        @JsonProperty("isPersonalSendStarted")
        private final boolean personalSendStarted;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Removed {
        private final String noticeId;
        private final String status;
        private final OffsetDateTime removedAt;
    }
}
