package com.moduta.notification.application.notice.dto;

import java.time.OffsetDateTime;
import lombok.*;

/** F-NTF-05 공지 게시·열람·삭제 */
public final class NoticeWriteResult {
    private NoticeWriteResult() {}

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Posted {
        private final String noticeId;
        private final String noticeType;
        private final String status;
        private final OffsetDateTime postedAt;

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
