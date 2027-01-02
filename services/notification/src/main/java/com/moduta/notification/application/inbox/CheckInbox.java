package com.moduta.notification.application.inbox;

import static com.moduta.notification.domain.NotificationError.NTF_NOTIFICATION_EXPIRED;
import static java.util.Objects.requireNonNull;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.notification.application.inbox.dto.*;
import java.time.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-NTF-02 내 알림 확인 */
@Service
@RequiredArgsConstructor
public class CheckInbox {
    private static final int INBOX_DAYS = 14;
    private final InboxStore store;
    private final DatabaseTime time;

    @Transactional
    public InboxResult execute(InboxCommand command) {
        var scope = InboxScope.from(command);
        if (command.getAction() == InboxCommand.Action.OPEN) {
            return open(scope, requireNonNull(command.getNotificationId()));
        }
        var cutoff = time.now().atOffset(ZoneOffset.UTC).minusDays(INBOX_DAYS);
        if (command.getAction() == InboxCommand.Action.COUNT) {
            return InboxResult.builder()
                    .unreadCount(store.unread(scope, cutoff))
                    .build();
        }
        return InboxResult.builder()
                .page(store.list(scope, cutoff, command.getAfter(), command.getSize()))
                .build();
    }

    private InboxResult open(InboxScope scope, String notificationId) {
        var detail = store.lockVisible(scope, notificationId);
        var item = detail.item();
        var now = time.now().atOffset(ZoneOffset.UTC);
        var cutoff = now.minusDays(INBOX_DAYS);
        if (!item.receivedAt().isAfter(cutoff)) throw NTF_NOTIFICATION_EXPIRED.failure();

        var readAt = item.readAt();
        boolean first = false;
        if (readAt == null) {
            first = store.recordFirstRead(item, scope.accountId(), now);
            readAt = first ? now : store.firstReadAt(notificationId, scope.accountId());
        }
        return InboxResult.builder()
                .item(item)
                .readAt(readAt)
                .firstRead(first)
                .unreadCount(store.unread(scope, cutoff))
                .params(detail.params())
                .linkStatus(linkStatus(item))
                .build();
    }

    private String linkStatus(InboxResult.Item item) {
        var mark = item.markReason();
        if (mark != null && (mark.equals("RELEASED") || mark.equals("REASSIGNED"))) return mark;
        return item.businessId() == null && item.noticeId() == null ? "NONE" : "ACTIVE";
    }
}
