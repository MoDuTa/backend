package com.moduta.notification.application.notice.dto;

import java.util.List;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-05 공지 게시·열람·삭제 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PostNoticeCommand {
    private final String postedBy;
    private final String noticeType;
    private final String title;
    private final String body;
    private final @Nullable List<String> tenantIds;
    private final @Nullable List<String> roles;
    private final @Nullable List<String> sources;
    private final @Nullable String sendValidUntil;
}
