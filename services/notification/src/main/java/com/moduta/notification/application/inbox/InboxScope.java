package com.moduta.notification.application.inbox;

import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.notification.domain.NotificationError.*;

import com.moduta.notification.application.inbox.dto.InboxCommand;
import org.jspecify.annotations.Nullable;

/** F-NTF-02 내 알림 확인. 목록·건수·개별 열기에서 같은 수신 범위를 적용한다. */
record InboxScope(
        String accountId,
        @Nullable String targetType,
        String targetId,
        @Nullable String tenantId) {
    static InboxScope from(InboxCommand command) {
        String account = command.getAccountId();
        var role = command.getRole();
        var filter = command.getTenantId();
        if (filter != null && role != CENTRAL_MASTER && role != CENTRAL_GENERAL) {
            throw NTF_ROLE_NOT_ALLOWED.failure();
        }
        return switch (role) {
            case CITIZEN, DRIVER -> new InboxScope(account, "APP", account, null);
            case TENANT_MASTER, TENANT_GENERAL -> {
                var tenant = command.getUserTenantId();
                if (tenant == null) throw NTF_ROLE_NOT_ALLOWED.failure();
                yield new InboxScope(account, "WEB_ROLE", role.name(), tenant);
            }
            case CENTRAL_MASTER, CENTRAL_GENERAL -> new InboxScope(account, "WEB_ROLE", role.name(), filter);
            case BILLING_OPERATOR -> {
                if (command.getAccountStatusVersion() == null) throw NTF_ACCOUNT_STATUS_VERSION_REQUIRED.failure();
                yield new InboxScope(account, "WEB_OPERATOR", account, null);
            }
            // RT-GWY-87에서 역할을 검사한다. 수신 범위가 정의되지 않은 역할에 대응하는 행은 없다.
            default -> new InboxScope(account, null, account, null);
        };
    }
}
