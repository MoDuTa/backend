package com.moduta.notification.api.me.inbox;

import static com.moduta.notification.application.inbox.dto.InboxCommand.Action.*;
import static com.moduta.notification.domain.NotificationError.NTF_INVALID_REQUEST;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.*;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.notification.api.me.inbox.dto.InboxResponse;
import com.moduta.notification.api.me.inbox.mapper.MeInboxApiMapper;
import com.moduta.notification.application.inbox.CheckInbox;
import com.moduta.notification.application.inbox.dto.InboxCommand;
import com.moduta.notification.application.inbox.dto.InboxCommand.InboxKey;
import jakarta.validation.constraints.Pattern;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;

/** F-NTF-02 내 알림 확인 */
@RestController
@RequestMapping("/me/notification/notifications")
@RequiredArgsConstructor
public class MeInboxController {
    private static final String UUID_V7 = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
    // PostgreSQL timestamptz의 유한한 최솟값(율리우스일 0)과 마지막 마이크로초다.
    private static final OffsetDateTime MIN_RECEIVED_AT = OffsetDateTime.parse("-4713-11-24T00:00:00Z");
    private static final OffsetDateTime MAX_RECEIVED_AT = OffsetDateTime.parse("+294276-12-31T23:59:59.999999Z");
    private final CheckInbox inbox;
    private final CursorCodec cursors;
    private final MeInboxApiMapper mapper;

    /** API-NTF-06 알림 목록 */
    @GetMapping
    public PageResponse<InboxResponse.Summary> listNotifications(
            CurrentUser user,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Nullable @Pattern(regexp = "[1-9]|[1-4][0-9]|50") String size,
            @RequestParam(required = false) @Nullable @Pattern(regexp = "(?!000)[0-9]{3}") String tenantId) {
        Object[] conditions = {user.userId(), user.role(), user.tenantId(), tenantId};
        var command = command(user, LIST)
                .tenantId(tenantId)
                .size(size == null ? 20 : Integer.parseInt(size))
                .after(decode(cursor, conditions))
                .build();
        var page = Objects.requireNonNull(inbox.execute(command).getPage()).map(mapper::summary);
        return PageResponse.of(page.items(), cursors.encode(page.nextKey(), conditions), page.size());
    }

    /** API-NTF-07 안 읽은 건수 */
    @GetMapping("/unread-count")
    public ApiResponse<InboxResponse.Count> getUnreadCount(CurrentUser user) {
        return ApiResponse.of(mapper.count(inbox.execute(command(user, COUNT).build())));
    }

    /** API-NTF-08 개별 열기·읽음 처리 */
    @PostMapping("/{notificationId}/reads")
    public ApiResponse<InboxResponse.Opened> openNotification(
            CurrentUser user, @PathVariable @Pattern(regexp = UUID_V7) String notificationId) {
        var command = command(user, OPEN).notificationId(notificationId).build();
        var result = inbox.execute(command);
        return ApiResponse.of(mapper.opened(Objects.requireNonNull(result.getItem()), result));
    }

    private InboxCommand.InboxCommandBuilder command(CurrentUser user, InboxCommand.Action action) {
        var tenant = user.tenantId();
        return InboxCommand.builder()
                .action(action)
                .accountId(user.userId())
                .role(user.role())
                .userTenantId(tenant == null ? null : tenant.value())
                .accountStatusVersion(user.accountStatusVersion());
    }

    private @Nullable InboxKey decode(@Nullable String cursor, Object[] conditions) {
        if (cursor == null) return null;
        InboxKey key;
        try {
            key = cursors.decode(cursor, InboxKey.class, conditions);
        } catch (BusinessException e) {
            throw NTF_INVALID_REQUEST.failure();
        }
        if (key == null
                || key.receivedAt() == null
                || key.receivedAt().isBefore(MIN_RECEIVED_AT)
                || key.receivedAt().isAfter(MAX_RECEIVED_AT)
                || key.notificationId() == null
                || !key.notificationId().matches(UUID_V7)) {
            throw NTF_INVALID_REQUEST.failure();
        }
        return key;
    }
}
