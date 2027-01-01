package com.moduta.notification.api.me.notice;

import static com.moduta.notification.domain.NotificationError.NTF_INVALID_REQUEST;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.*;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.notification.api.me.notice.dto.NoticeResponse;
import com.moduta.notification.api.me.notice.mapper.MeNoticeApiMapper;
import com.moduta.notification.application.notice.ReadNotices;
import com.moduta.notification.application.notice.dto.NoticeCommand;
import com.moduta.notification.application.notice.dto.NoticeCommand.NoticeKey;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

/** F-NTF-05 공지 게시·열람·삭제 */
@RestController
@RequestMapping("/me/notification/notices")
@RequiredArgsConstructor
public class MeNoticeController {
    private static final Pattern ID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    private static final Set<String> TYPES = Set.of("GENERAL", "IMPORTANT", "TERMS", "POLICY");
    private static final Set<String> FILTERS = Set.of("size", "cursor", "noticeType", "tenantId");
    // PostgreSQL timestamptz의 유한한 최솟값과 마지막 마이크로초를 포함한다.
    private static final OffsetDateTime MIN_POSTED_AT = OffsetDateTime.parse("-4713-11-24T00:00:00Z");
    private static final OffsetDateTime MAX_POSTED_AT = OffsetDateTime.parse("+294276-12-31T23:59:59.999999Z");
    private final ReadNotices notices;
    private final MeNoticeApiMapper mapper;
    private final CursorCodec cursors;

    /** API-NTF-11 공지 목록 */
    @GetMapping
    public PageResponse<NoticeResponse.Summary> list(
            CurrentUser user, @RequestParam MultiValueMap<String, String> params) {
        params.forEach((name, values) -> {
            if (!FILTERS.contains(name)) return;
            if (values.size() != 1 || values.getFirst().isBlank()) throw NTF_INVALID_REQUEST.failure();
        });
        String type = params.getFirst("noticeType");
        String tenant = params.getFirst("tenantId");
        String size = params.getFirst("size");
        if ((type != null && !TYPES.contains(type))
                || (tenant != null && !tenant.matches("(?!000)[0-9]{3}"))
                || (size != null && !size.matches("[1-9]|[1-4][0-9]|50"))) throw NTF_INVALID_REQUEST.failure();

        Object[] scope = {"API-NTF-11", user.role(), user.tenantId(), type, tenant};
        var command = viewer(user)
                .noticeType(type)
                .tenantId(tenant)
                .size(size == null ? 20 : Integer.parseInt(size))
                .after(decode(params.getFirst("cursor"), scope))
                .build();
        var page = notices.execute(command).map(mapper::summary);
        return PageResponse.of(page.items(), cursors.encode(page.nextKey(), scope), page.size());
    }

    /** API-NTF-12 공지 본문 */
    @GetMapping("/{noticeId}")
    public ApiResponse<NoticeResponse.Detail> detail(CurrentUser user, @PathVariable String noticeId) {
        if (!ID.matcher(noticeId).matches()) throw NTF_INVALID_REQUEST.failure();
        var page = notices.execute(viewer(user).noticeId(noticeId).size(1).build());
        return ApiResponse.of(mapper.detail(page.items().getFirst()));
    }

    private NoticeCommand.NoticeCommandBuilder viewer(CurrentUser user) {
        return NoticeCommand.builder()
                .role(user.role())
                .userTenantId(user.tenantId() == null ? null : user.tenantId().value());
    }

    private @Nullable NoticeKey decode(@Nullable String cursor, Object[] scope) {
        if (cursor == null) return null;
        NoticeKey key;
        try {
            key = cursors.decode(cursor, NoticeKey.class, scope);
        } catch (BusinessException invalidCursor) {
            throw NTF_INVALID_REQUEST.failure();
        }
        if (key == null
                || key.postedAt() == null
                || key.postedAt().isBefore(MIN_POSTED_AT)
                || key.postedAt().isAfter(MAX_POSTED_AT)
                || key.noticeId() == null
                || !ID.matcher(key.noticeId()).matches()
                || !cursor.equals(cursors.encode(key, scope))) throw NTF_INVALID_REQUEST.failure();
        return key;
    }
}
