package com.moduta.notification.application.notice.dto;

import com.moduta.common.core.user.UserRole;
import java.time.OffsetDateTime;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-05 공지 게시·열람·삭제 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class NoticeCommand {
    private final UserRole role;
    private final @Nullable String userTenantId;
    private final @Nullable String tenantId;
    private final @Nullable String noticeType;
    private final @Nullable String noticeId;
    private final int size;
    private final @Nullable NoticeKey after;

    public record NoticeKey(OffsetDateTime postedAt, String noticeId) {}
}
